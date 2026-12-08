package com.harsh.pdfhinditranslator.translation_engine

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.json.JSONObject
import java.io.File

/**
 * AI4Bharat IndicTrans2 (distilled 200M, English → Hindi, INT8 ONNX) with greedy decoding.
 * The decoder is re-run on the whole prefix each step (no KV cache): slower but independent of the
 * exact past-key-value tensor names of the export. Input names are discovered from the ONNX graphs.
 */
class IndicEngine(dir: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
    private val enc = env.createSession(File(dir, "encoder_model.onnx").absolutePath, opts)
    private val dec = env.createSession(File(dir, "decoder_model.onnx").absolutePath, opts)
    private val sp = SpModel.parse(File(dir, "model.SRC").readBytes())
    private val srcDict = readDict(File(dir, "dict.SRC.json"))
    private val tgtTokens: Array<String?>
    private val eosId: Int
    private val padId: Int
    private val unkId: Int
    private val startId: Int
    private val logitsIdx: Int

    init {
        val tgt = readDict(File(dir, "dict.TGT.json"))
        val maxId = tgt.values.maxOrNull() ?: 0
        tgtTokens = arrayOfNulls(maxId + 1)
        for ((t, i) in tgt) tgtTokens[i] = t
        var cfgStart = 2
        var cfgEos = 2
        var cfgPad = 1
        val cfg = File(dir, "config.json")
        if (cfg.exists()) {
            runCatching {
                val j = JSONObject(cfg.readText())
                cfgStart = j.optInt("decoder_start_token_id", cfgStart)
                cfgEos = j.optInt("eos_token_id", cfgEos)
                cfgPad = j.optInt("pad_token_id", cfgPad)
            }
        }
        eosId = tgt["</s>"] ?: cfgEos
        padId = tgt["<pad>"] ?: cfgPad
        unkId = srcDict["<unk>"] ?: 3
        startId = cfgStart
        logitsIdx = dec.outputNames.toList().indexOf("logits").let { if (it < 0) 0 else it }
    }

    private fun readDict(f: File): Map<String, Int> {
        val j = JSONObject(f.readText())
        val m = HashMap<String, Int>(j.length() * 2)
        val keys = j.keys()
        while (keys.hasNext()) { val k = keys.next(); m[k] = j.getInt(k) }
        return m
    }

    private fun tag(name: String): Long =
        (srcDict[name] ?: throw IllegalStateException("Language tag $name is missing from dict.SRC.json")).toLong()

    /** int64 or int32 tensor depending on what the graph input declares. */
    private fun idTensor(s: OrtSession, name: String, data: LongArray): OnnxTensor {
        val type = (s.inputInfo[name]?.info as? TensorInfo)?.type
        return if (type == OnnxJavaType.INT32) OnnxTensor.createTensor(env, arrayOf(IntArray(data.size) { data[it].toInt() }))
        else OnnxTensor.createTensor(env, arrayOf(data))
    }

    fun translate(text: String): String {
        val clean = IndicText.preprocess(text)
        if (clean.isBlank()) return text
        val ids = ArrayList<Long>()
        ids.add(tag("eng_Latn"))
        ids.add(tag("hin_Deva"))
        for (p in sp.encode(clean)) ids.add((srcDict[p] ?: unkId).toLong())
        while (ids.size > 255) ids.removeAt(ids.size - 1)
        ids.add(eosId.toLong())
        val out = generate(ids.toLongArray())
        return IndicText.detokenize(out.mapNotNull { id ->
            val t = tgtTokens.getOrNull(id)
            if (t == null || t == "</s>" || t == "<s>" || t == "<pad>" || t == "<unk>") null else t
        })
    }

    private fun generate(src: LongArray): List<Int> {
        val s = src.size
        val ones = LongArray(s) { 1L }
        val out = ArrayList<Int>()
        val encIn = HashMap<String, OnnxTensor>()
        try {
            for (n in enc.inputNames) {
                encIn[n] = when {
                    "input_ids" in n -> idTensor(enc, n, src)
                    "attention_mask" in n -> idTensor(enc, n, ones)
                    else -> throw IllegalStateException("Unsupported encoder input '$n' (inputs: ${enc.inputNames})")
                }
            }
            enc.run(encIn).use { encRes ->
                val encOut = encRes[0] as OnnxTensor
                val dIds = ArrayList<Long>()
                dIds.add(startId.toLong())
                val maxNew = minOf(256, s * 2 + 16)
                for (step in 0 until maxNew) {
                    val next = decodeStep(dIds, encOut, ones)
                    if (next == eosId) break
                    out.add(next)
                    dIds.add(next.toLong())
                    if (repeating(out)) break
                }
            }
        } finally {
            encIn.values.forEach { it.close() }
        }
        return out
    }

    private fun decodeStep(dIds: List<Long>, encOut: OnnxTensor, encMask: LongArray): Int {
        val inputs = HashMap<String, OnnxTensor>()
        try {
            for (n in dec.inputNames) {
                inputs[n] = when {
                    "encoder_hidden" in n -> encOut
                    "encoder_attention_mask" in n -> idTensor(dec, n, encMask)
                    "input_ids" in n -> idTensor(dec, n, dIds.toLongArray())
                    "attention_mask" in n -> idTensor(dec, n, LongArray(dIds.size) { 1L })
                    else -> throw IllegalStateException("Unsupported decoder input '$n' (inputs: ${dec.inputNames})")
                }
            }
            dec.run(inputs).use { res ->
                val logits = res[logitsIdx] as OnnxTensor
                val shape = logits.info.shape
                check(shape.size == 3) { "Unexpected logits shape ${shape.toList()}" }
                val t = shape[1].toInt()
                val v = shape[2].toInt()
                val fb = logits.floatBuffer
                val base = (t - 1) * v
                var best = 0
                var bv = -Float.MAX_VALUE
                for (i in 0 until v) {
                    if (i == padId) continue
                    val x = fb.get(base + i)
                    if (x > bv) { bv = x; best = i }
                }
                return best
            }
        } finally {
            inputs.forEach { (_, tensor) -> if (tensor !== encOut) tensor.close() }
        }
    }

    private fun repeating(o: List<Int>): Boolean {
        val n = o.size
        for (p in 1..6) {
            val reps = if (p == 1) 6 else 3
            val len = reps * p
            if (n < len) continue
            var ok = true
            for (i in 0 until len - p) if (o[n - 1 - i] != o[n - 1 - i - p]) { ok = false; break }
            if (ok) return true
        }
        return false
    }

    override fun close() {
        try { enc.close() } catch (_: Exception) { }
        try { dec.close() } catch (_: Exception) { }
        try { opts.close() } catch (_: Exception) { }
    }
}
