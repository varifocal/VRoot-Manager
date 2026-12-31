package ab.c.ksu

import com.android.apksig.ApkSigner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Repacks a downloaded KernelSU-Next Manager APK with a custom display label ("VRoot")
 * and renamed package/authority strings in its binary AndroidManifest.xml, then
 * signs the output with APK Signature Scheme v1 + v2 via com.android.apksig.
 */
object AxmlSpoofer {

    fun spoofAndSign(
        inputApk: File,
        outputApk: File,
        displayName: String = "VRoot",
        stealthPackage: String = "com.vroot.sys",
        log: (String) -> Unit,
    ) {
        val unsignedApk = File(outputApk.parentFile, "vroot-unsigned.apk")
        val replacements = linkedMapOf(
            "KernelSU Next" to displayName,
            "KernelSU-Next" to displayName,
            "KernelSU" to displayName,
            "com.rifsxd.ksunext" to stealthPackage,
            "me.weishu.kernelsu" to stealthPackage,
        )

        log("Unpacking APK and patching AndroidManifest.xml...\n")
        ZipFile(inputApk).use { zf ->
            ZipOutputStream(FileOutputStream(unsignedApk)).use { zos ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (name.startsWith("META-INF/") &&
                        (name.endsWith(".SF") || name.endsWith(".RSA") ||
                            name.endsWith(".DSA") || name.endsWith(".EC") ||
                            name == "META-INF/MANIFEST.MF")
                    ) {
                        continue
                    }

                    val raw = zf.getInputStream(entry).use { it.readBytes() }
                    val data = if (name == "AndroidManifest.xml") {
                        patchAxmlStringPool(raw, replacements, log)
                    } else {
                        raw
                    }

                    val outEntry = ZipEntry(name)
                    if (entry.method == ZipEntry.STORED) {
                        outEntry.method = ZipEntry.STORED
                        outEntry.size = data.size.toLong()
                        outEntry.compressedSize = data.size.toLong()
                        val crc = CRC32()
                        crc.update(data)
                        outEntry.crc = crc.value
                    } else {
                        outEntry.method = ZipEntry.DEFLATED
                    }
                    zos.putNextEntry(outEntry)
                    zos.write(data)
                    zos.closeEntry()
                }
            }
        }

        log("Generating local RSA-2048 signing key and signing APK (v1 + v2)...\n")
        val (privateKey, cert) = generateSelfSignedCert("CN=VRoot")
        val signerConfig = ApkSigner.SignerConfig.Builder(
            "vroot",
            privateKey,
            listOf(cert),
        ).build()

        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(unsignedApk)
            .setOutputApk(outputApk)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(false)
            .build()
            .sign()

        unsignedApk.delete()
        log("Signed repacked APK: ${outputApk.name} (${outputApk.length() / 1024} KB)\n")
    }

    private fun patchAxmlStringPool(
        axml: ByteArray,
        replacements: Map<String, String>,
        log: (String) -> Unit,
    ): ByteArray {
        val buf = ByteBuffer.wrap(axml).order(ByteOrder.LITTLE_ENDIAN)
        if (axml.size < 36 || buf.getShort(0).toInt() != 0x0003) {
            log("Warning: unexpected AXML header, keeping original manifest.\n")
            return axml
        }

        val spStart = buf.getShort(2).toInt() and 0xFFFF
        val spType = buf.getShort(spStart).toInt() and 0xFFFF
        if (spType != 0x0001) {
            log("Warning: StringPool chunk not found at offset $spStart.\n")
            return axml
        }

        val spHeaderSize = buf.getShort(spStart + 2).toInt() and 0xFFFF
        val spChunkSize = buf.getInt(spStart + 4)
        val stringCount = buf.getInt(spStart + 8)
        val styleCount = buf.getInt(spStart + 12)
        val flags = buf.getInt(spStart + 16)
        val stringsStart = buf.getInt(spStart + 20)
        val stylesStart = buf.getInt(spStart + 24)
        val isUtf8 = (flags and (1 shl 8)) != 0

        val offsets = IntArray(stringCount) { i ->
            buf.getInt(spStart + spHeaderSize + i * 4)
        }
        val stringsBase = spStart + stringsStart
        val decoded = ArrayList<String>(stringCount)
        var patchedCount = 0

        for (i in 0 until stringCount) {
            val pos = stringsBase + offsets[i]
            var s = if (isUtf8) readUtf8String(axml, pos) else readUtf16String(axml, pos)
            for ((from, to) in replacements) {
                if (s == from || s.startsWith("$from.")) {
                    s = s.replaceFirst(from, to)
                    patchedCount++
                    break
                }
            }
            decoded.add(s)
        }

        log("Patched $patchedCount string entries in AndroidManifest.xml.\n")

        val newOffsets = IntArray(stringCount)
        val strOut = ByteArrayOutputStream()
        for (i in 0 until stringCount) {
            newOffsets[i] = strOut.size()
            if (isUtf8) {
                writeUtf8String(strOut, decoded[i])
            } else {
                writeUtf16String(strOut, decoded[i])
            }
        }
        while (strOut.size() % 4 != 0) strOut.write(0)
        val newStringsBytes = strOut.toByteArray()

        val stylesBytes = if (styleCount > 0 && stylesStart > 0) {
            axml.copyOfRange(spStart + stylesStart, spStart + spChunkSize)
        } else {
            ByteArray(0)
        }

        val offsetsSize = stringCount * 4
        val styleOffsetsSize = styleCount * 4
        val newStringsStart = spHeaderSize + offsetsSize + styleOffsetsSize
        val newStylesStart = if (styleCount > 0) newStringsStart + newStringsBytes.size else 0
        val newSpChunkSize = newStringsStart + newStringsBytes.size + stylesBytes.size

        val spOut = ByteBuffer.allocate(newSpChunkSize).order(ByteOrder.LITTLE_ENDIAN)
        spOut.putShort(0x0001)
        spOut.putShort(spHeaderSize.toShort())
        spOut.putInt(newSpChunkSize)
        spOut.putInt(stringCount)
        spOut.putInt(styleCount)
        spOut.putInt(flags)
        spOut.putInt(newStringsStart)
        spOut.putInt(newStylesStart)
        for (o in newOffsets) spOut.putInt(o)
        if (styleCount > 0) {
            spOut.put(axml, spStart + spHeaderSize + offsetsSize, styleOffsetsSize)
        }
        spOut.put(newStringsBytes)
        if (stylesBytes.isNotEmpty()) spOut.put(stylesBytes)

        val tail = axml.copyOfRange(spStart + spChunkSize, axml.size)
        val newTotalSize = spStart + newSpChunkSize + tail.size
        val finalOut = ByteBuffer.allocate(newTotalSize).order(ByteOrder.LITTLE_ENDIAN)
        finalOut.put(axml, 0, spStart)
        finalOut.putInt(4, newTotalSize)
        finalOut.put(spOut.array())
        finalOut.put(tail)
        return finalOut.array()
    }

    private fun readUtf8String(data: ByteArray, offset: Int): String {
        var p = offset
        val u16Len = data[p++].toInt() and 0xFF
        if ((u16Len and 0x80) != 0) p++
        var byteLen = data[p++].toInt() and 0xFF
        if ((byteLen and 0x80) != 0) {
            byteLen = ((byteLen and 0x7F) shl 8) or (data[p++].toInt() and 0xFF)
        }
        return String(data, p, byteLen, StandardCharsets.UTF_8)
    }

    private fun writeUtf8String(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(StandardCharsets.UTF_8)
        writeUtf8Len(out, s.length)
        writeUtf8Len(out, bytes.size)
        out.write(bytes)
        out.write(0)
    }

    private fun writeUtf8Len(out: ByteArrayOutputStream, len: Int) {
        if (len >= 0x80) {
            out.write(((len shr 8) and 0x7F) or 0x80)
            out.write(len and 0xFF)
        } else {
            out.write(len)
        }
    }

    private fun readUtf16String(data: ByteArray, offset: Int): String {
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var p = offset
        var len = b.getShort(p).toInt() and 0xFFFF
        p += 2
        if ((len and 0x8000) != 0) {
            len = ((len and 0x7FFF) shl 16) or (b.getShort(p).toInt() and 0xFFFF)
            p += 2
        }
        return String(data, p, len * 2, StandardCharsets.UTF_16LE)
    }

    private fun writeUtf16String(out: ByteArrayOutputStream, s: String) {
        val len = s.length
        if (len >= 0x8000) {
            val hi = ((len shr 16) and 0x7FFF) or 0x8000
            val lo = len and 0xFFFF
            out.write(hi and 0xFF); out.write((hi shr 8) and 0xFF)
            out.write(lo and 0xFF); out.write((lo shr 8) and 0xFF)
        } else {
            out.write(len and 0xFF); out.write((len shr 8) and 0xFF)
        }
        out.write(s.toByteArray(StandardCharsets.UTF_16LE))
        out.write(0); out.write(0)
    }

    private fun generateSelfSignedCert(commonName: String): Pair<PrivateKey, X509Certificate> {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()

        val sha256WithRsaOid = derSeq(
            derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)),
            byteArrayOf(0x05, 0x00),
        )
        val cnVal = commonName.removePrefix("CN=")
        val dn = derSeq(
            derSet(
                derSeq(
                    derOid(intArrayOf(2, 5, 4, 3)),
                    derTag(0x0C, cnVal.toByteArray(StandardCharsets.UTF_8)),
                )
            )
        )
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val notBefore = Date(System.currentTimeMillis() - 86_400_000L)
        val notAfter = Date(System.currentTimeMillis() + 3650L * 86_400_000L)
        val validity = derSeq(
            derTag(0x17, fmt.format(notBefore).toByteArray(StandardCharsets.US_ASCII)),
            derTag(0x17, fmt.format(notAfter).toByteArray(StandardCharsets.US_ASCII)),
        )
        val serial = derInt(BigInteger.valueOf(System.currentTimeMillis()))
        val version = derTag(0xA0, derInt(BigInteger.valueOf(2)))

        val tbs = derSeq(version, serial, sha256WithRsaOid, dn, validity, dn, kp.public.encoded)
        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(kp.private)
            update(tbs)
        }.sign()
        val sigBitString = derTag(0x03, byteArrayOf(0x00) + sig)
        val certDer = derSeq(tbs, sha256WithRsaOid, sigBitString)

        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        return kp.private to cert
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 0x80 -> out.write(len)
            len < 0x100 -> { out.write(0x81); out.write(len) }
            len < 0x10000 -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xFF) }
            else -> {
                out.write(0x83)
                out.write(len shr 16); out.write((len shr 8) and 0xFF); out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun derSeq(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (i in items) out.write(i)
        return derTag(0x30, out.toByteArray())
    }

    private fun derSet(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (i in items) out.write(i)
        return derTag(0x31, out.toByteArray())
    }

    private fun derInt(v: BigInteger): ByteArray = derTag(0x02, v.toByteArray())

    private fun derOid(nodes: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(nodes[0] * 40 + nodes[1])
        for (i in 2 until nodes.size) {
            var v = nodes[i]
            val stack = IntArray(8)
            var count = 0
            stack[count++] = v and 0x7F
            v = v ushr 7
            while (v > 0) {
                stack[count++] = (v and 0x7F) or 0x80
                v = v ushr 7
            }
            for (j in count - 1 downTo 0) out.write(stack[j])
        }
        return derTag(0x06, out.toByteArray())
    }
}
