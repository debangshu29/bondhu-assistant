package com.bondhu.assistant.voice

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.nio.ByteOrder

/**
 * Compresses recorded 16 kHz mono 16-bit PCM WAV -> tiny AAC-LC `.m4a` (~24 kbps ≈ 3 KB/s vs 32 KB/s WAV —
 * **90%+ smaller upload** on Indian SIM mobile data!).
 * Falls back safely to the original WAV if any OEM codec rejects encoding.
 */
object AudioCompressor {
    private const val TAG = "BondhuAudio"
    private const val SAMPLE_RATE = 16000
    private const val BIT_RATE = 24_000
    private const val CHANNEL_COUNT = 1

    fun compressWavToM4a(wavFile: File, outputFile: File): File? {
        if (!wavFile.exists() || wavFile.length() <= 44L) return null
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        return try {
            if (outputFile.exists()) outputFile.delete()
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNEL_COUNT).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()
            val readBuf = ByteArray(4096)
            var inputDone = false
            var outputDone = false
            var totalSamples = 0L

            FileInputStream(wavFile).use { fis ->
                // Skip 44-byte RIFF/WAVE header
                fis.skip(44L)
                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            inBuf?.clear()
                            val n = fis.read(readBuf, 0, minOf(readBuf.size, inBuf?.remaining() ?: 0))
                            if (n <= 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, (totalSamples * 1_000_000L) / SAMPLE_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                inBuf?.put(readBuf, 0, n)
                                val ptsUs = (totalSamples * 1_000_000L) / SAMPLE_RATE
                                totalSamples += (n / 2) // 16-bit mono = 2 bytes/sample
                                codec.queueInputBuffer(inIdx, 0, n, ptsUs, 0)
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                                outBuf.order(ByteOrder.BIG_ENDIAN)
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }
            if (outputFile.exists() && outputFile.length() > 512L && outputFile.length() < wavFile.length()) {
                outputFile
            } else {
                outputFile.delete()
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "M4A compress fallback to WAV: ${e.javaClass.simpleName}")
            try { outputFile.delete() } catch (_: Exception) {}
            null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            if (muxerStarted) try { muxer?.stop() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
        }
    }
}
