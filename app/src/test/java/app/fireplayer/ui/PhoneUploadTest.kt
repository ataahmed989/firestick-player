package app.fireplayer.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class PhoneUploadTest {

    private fun request(head: String, body: ByteArray = ByteArray(0)) = ByteArrayInputStream(head.toByteArray() + body)

    @Test fun rejectsOverMaxBytes() {
        val out = ByteArrayOutputStream()
        val upload = PhoneUpload.exchange(request("POST /upload?name=a.jpg HTTP/1.1\r\nContent-Length: 101\r\n\r\n"), out, "page", maxBytes = 100)
        assertNull(upload)
        assertTrue(out.toString().startsWith("HTTP/1.1 413 "))
    }

    @Test fun keepsAnUploadWithinMaxBytes() {
        val body = ByteArray(100) { it.toByte() }
        val out = ByteArrayOutputStream()
        val upload = PhoneUpload.exchange(request("POST /upload?name=my%20photo.jpg HTTP/1.1\r\nContent-Length: 100\r\n\r\n", body), out, "page", maxBytes = 100)
        assertNotNull(upload)
        assertEquals("my photo.jpg", upload!!.name)
        assertArrayEquals(body, upload.body)
        // Answered by the caller once it's kept.
        assertEquals(0, out.size())
    }

    @Test fun anythingElseGetsThePage() {
        val out = ByteArrayOutputStream()
        assertNull(PhoneUpload.exchange(request("GET / HTTP/1.1\r\n\r\n"), out, "<p>page</p>", maxBytes = 100))
        val answer = out.toString()
        assertTrue(answer.startsWith("HTTP/1.1 200 "))
        assertTrue(answer.endsWith("<p>page</p>"))
    }

    @Test fun pictureCropIsCentredSquare() {
        // Landscape: the middle of its width; portrait: the middle of its height; square: all of it.
        assertArrayEquals(intArrayOf(500, 0, 3000), PhotoFit.square(4000, 3000))
        assertArrayEquals(intArrayOf(0, 500, 3000), PhotoFit.square(3000, 4000))
        assertArrayEquals(intArrayOf(0, 0, 320), PhotoFit.square(320, 320))
        assertArrayEquals(intArrayOf(1, 0, 383), PhotoFit.square(385, 383))
        // Decoded no smaller than the saved square needs, before it's cropped.
        assertTrue(PhotoFit.DECODE >= PhotoFit.SIDE)
        assertEquals(4, ImageFit.sampleSize(4000, 3000, PhotoFit.DECODE, PhotoFit.DECODE))
    }

    @Test fun exifRotationMapping() {
        assertEquals(0, PhotoFit.rotation(1))
        assertEquals(0, PhotoFit.rotation(0))
        assertEquals(90, PhotoFit.rotation(6))
        assertEquals(180, PhotoFit.rotation(3))
        assertEquals(270, PhotoFit.rotation(8))
        // Mirrored ones turn as their plain ones.
        assertEquals(90, PhotoFit.rotation(5))
        assertEquals(270, PhotoFit.rotation(7))
        assertEquals(180, PhotoFit.rotation(4))
        assertEquals(0, PhotoFit.rotation(2))
    }
}
