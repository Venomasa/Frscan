package com.frscan.app

import com.frscan.app.engine.ExportFormat
import com.frscan.app.engine.PickRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickRequestTest {

    @Test
    fun parse_readsTypeAndExtraMimeTypes() {
        val any = PickRequest.parse("*/*", null, false)
        assertTrue(any.acceptsPdf && any.acceptsJpeg)
        assertEquals(ExportFormat.PDF, any.defaultFormat)

        val images = PickRequest.parse("image/*", null, true)
        assertFalse(images.acceptsPdf)
        assertTrue(images.acceptsJpeg)
        assertEquals(ExportFormat.JPG, images.defaultFormat)

        val pdf = PickRequest.parse("application/pdf", null, false)
        assertTrue(pdf.acceptsPdf)
        assertFalse(pdf.acceptsJpeg)

        // EXTRA_MIME_TYPES wins over the type
        val extra = PickRequest.parse("*/*", listOf("image/png", "image/jpeg"), false)
        assertFalse(extra.acceptsPdf)
        assertTrue(extra.acceptsJpeg)

        assertFalse(PickRequest.parse("image/png", null, false).acceptsAnything)
        assertFalse(PickRequest.parse("text/plain", listOf(), false).acceptsAnything)
        assertTrue(PickRequest.parse(null, null, false).acceptsPdf)
        assertTrue(PickRequest.parse("IMAGE/JPEG", null, false).acceptsJpeg)
        assertTrue(PickRequest.parse("application/*", null, false).acceptsPdf)
    }

    @Test
    fun filesToReturn_onlyOneUnlessSeveralAreAllowed() {
        assertEquals(1, PickRequest(true, true, false).filesToReturn(5))
        assertEquals(5, PickRequest(true, true, true).filesToReturn(5))
        assertEquals(0, PickRequest(true, true, false).filesToReturn(0))
    }
}
