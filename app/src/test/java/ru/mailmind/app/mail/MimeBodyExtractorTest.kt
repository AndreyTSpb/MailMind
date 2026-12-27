package ru.mailmind.app.mail

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties
import javax.activation.DataHandler
import javax.mail.Session
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource

class MimeBodyExtractorTest {
    @Test
    fun readsAttachmentContentBySameIndexAsNames() {
        val session = Session.getInstance(Properties())
        val message = MimeMessage(session).apply {
            setFrom(InternetAddress("sender@example.com"))
            setSubject("Вложение")
            val text = MimeBodyPart().apply { setText("Текст письма", "UTF-8") }
            val file = MimeBodyPart().apply {
                fileName = "отчёт.txt"
                dataHandler = DataHandler(ByteArrayDataSource("содержимое".toByteArray(), "text/plain"))
            }
            setContent(MimeMultipart().apply { addBodyPart(text); addBodyPart(file) })
            saveChanges()
        }
        val extractor = MimeBodyExtractor()
        val parsed = extractor.extract(message)
        assertEquals("Текст письма", parsed.plain.trim())
        assertEquals(listOf("отчёт.txt"), parsed.attachments)

        val attachment = extractor.readAttachment(message, 0, 1024)
        assertEquals("отчёт.txt", attachment?.name)
        assertEquals("text/plain", attachment?.mimeType)
        assertArrayEquals("содержимое".toByteArray(), attachment?.bytes)
    }

    @Test
    fun replacesInlineCidImageWithDataUri() {
        val session = Session.getInstance(Properties())
        val message = MimeMessage(session).apply {
            setFrom(InternetAddress("sender@example.com"))
            setSubject("HTML с картинкой")
            val html = MimeBodyPart().apply {
                setContent(
                    "<html><body><p>Привет</p><img src=\"cid:logo%40example\"></body></html>",
                    "text/html; charset=utf-8",
                )
            }
            val image = MimeBodyPart().apply {
                dataHandler = DataHandler(
                    ByteArrayDataSource(byteArrayOf(1, 2, 3, 4), "image/png"),
                )
                fileName = "logo.png"
                disposition = "inline"
                setHeader("Content-ID", "<logo@example>")
            }
            setContent(MimeMultipart("related").apply { addBodyPart(html); addBodyPart(image) })
            saveChanges()
        }
        val document = MimeBodyExtractor().extractHtmlDocument(message)
        assertTrue(document.orEmpty(), document.orEmpty().contains("data:image/png;base64,AQIDBA=="))
        assertTrue(document.orEmpty().contains("Привет"))
    }
}
