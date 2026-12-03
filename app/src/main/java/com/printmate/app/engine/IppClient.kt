package com.printmate.app.engine

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight RFC 8010 / 8011 IPP (Internet Printing Protocol) client
 * for printing PDF / raw jobs directly to Wi-Fi & AirPrint printers.
 */
object IppClient {

    data class IppResult(val success: Boolean, val statusCode: Int, val message: String)

    fun testPrinter(host: String, port: Int, resourcePath: String): IppResult {
        val cleanPath = if (resourcePath.startsWith("/")) resourcePath else "/$resourcePath"
        val ippUri = "ipp://$host:$port$cleanPath"
        val httpUrl = "http://$host:$port$cleanPath"

        val payload = ByteArrayOutputStream().apply {
            val dos = DataOutputStream(this)
            dos.writeByte(1) // IPP major version 1.1 (universally supported)
            dos.writeByte(1) // minor
            dos.writeShort(0x000B) // Get-Printer-Attributes
            dos.writeInt(1) // request-id
            dos.writeByte(0x01) // operation-attributes-tag
            writeAttr(dos, 0x47, "attributes-charset", "utf-8")
            writeAttr(dos, 0x48, "attributes-natural-language", "en")
            writeAttr(dos, 0x45, "printer-uri", ippUri)
            dos.writeByte(0x03) // end-of-attributes-tag
            dos.flush()
        }.toByteArray()

        return sendIppRequest(httpUrl, payload)
    }

    fun printJob(
        host: String,
        port: Int,
        resourcePath: String,
        jobName: String,
        documentBytes: ByteArray,
        documentFormat: String = "application/pdf",
        copies: Int = 1
    ): IppResult {
        val cleanPath = if (resourcePath.startsWith("/")) resourcePath else "/$resourcePath"
        val ippUri = "ipp://$host:$port$cleanPath"
        val httpUrl = "http://$host:$port$cleanPath"

        val result = sendPrintJob(httpUrl, ippUri, jobName, documentBytes, documentFormat, copies)
        // If printer rejects application/pdf (0x040A), retry with application/octet-stream (auto-sense)
        if (!result.success && result.statusCode == 0x040A && documentFormat != "application/octet-stream") {
            return sendPrintJob(httpUrl, ippUri, jobName, documentBytes, "application/octet-stream", copies)
        }
        return result
    }

    private fun sendPrintJob(
        httpUrl: String,
        ippUri: String,
        jobName: String,
        documentBytes: ByteArray,
        documentFormat: String,
        copies: Int
    ): IppResult {
        val header = ByteArrayOutputStream().apply {
            val dos = DataOutputStream(this)
            dos.writeByte(1) // IPP 1.1
            dos.writeByte(1)
            dos.writeShort(0x0002) // Print-Job
            dos.writeInt((System.currentTimeMillis() and 0x7FFFFFFF).toInt())
            dos.writeByte(0x01) // operation-attributes-tag
            writeAttr(dos, 0x47, "attributes-charset", "utf-8")
            writeAttr(dos, 0x48, "attributes-natural-language", "en")
            writeAttr(dos, 0x45, "printer-uri", ippUri)
            writeAttr(dos, 0x42, "requesting-user-name", "PrintMate")
            writeAttr(dos, 0x42, "job-name", jobName.take(64))
            writeAttr(dos, 0x49, "document-format", documentFormat)
            if (copies > 1) {
                dos.writeByte(0x02) // job-attributes-tag
                writeIntAttr(dos, 0x21, "copies", copies)
            }
            dos.writeByte(0x03) // end-of-attributes-tag
            dos.flush()
        }.toByteArray()

        val combined = ByteArray(header.size + documentBytes.size)
        System.arraycopy(header, 0, combined, 0, header.size)
        System.arraycopy(documentBytes, 0, combined, header.size, documentBytes.size)

        return sendIppRequest(httpUrl, combined)
    }

    private fun sendIppRequest(httpUrl: String, body: ByteArray): IppResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(httpUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 30000
                doOutput = true
                setRequestProperty("Content-Type", "application/ipp")
                setRequestProperty("Accept", "application/ipp")
                setFixedLengthStreamingMode(body.size)
            }
            conn.outputStream.use { it.write(body) }

            val httpCode = conn.responseCode
            val stream = if (httpCode in 200..299) conn.inputStream else conn.errorStream
            val respBytes = stream?.use { it.readBytes() } ?: ByteArray(0)

            if (httpCode !in 200..299) {
                return IppResult(false, httpCode, "HTTP error $httpCode from printer")
            }

            if (respBytes.size >= 4) {
                val ippStatus = ((respBytes[2].toInt() and 0xFF) shl 8) or (respBytes[3].toInt() and 0xFF)
                val ok = ippStatus in 0x0000..0x00FF
                val msg = if (ok) "IPP job accepted (0x%04X)".format(ippStatus)
                else "Printer returned IPP status 0x%04X".format(ippStatus)
                IppResult(ok, ippStatus, msg)
            } else {
                IppResult(true, 0, "Sent to IPP printer (HTTP $httpCode)")
            }
        } catch (e: Exception) {
            IppResult(false, -1, e.localizedMessage ?: "IPP connection failed")
        } finally {
            conn?.disconnect()
        }
    }

    private fun writeAttr(dos: DataOutputStream, tag: Int, name: String, value: String) {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val valBytes = value.toByteArray(Charsets.UTF_8)
        dos.writeByte(tag)
        dos.writeShort(nameBytes.size)
        dos.write(nameBytes)
        dos.writeShort(valBytes.size)
        dos.write(valBytes)
    }

    private fun writeIntAttr(dos: DataOutputStream, tag: Int, name: String, value: Int) {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        dos.writeByte(tag)
        dos.writeShort(nameBytes.size)
        dos.write(nameBytes)
        dos.writeShort(4)
        dos.writeInt(value)
    }
}
