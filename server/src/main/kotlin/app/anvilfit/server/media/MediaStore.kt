// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.media

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageInputStream
import javax.sql.DataSource
import kotlin.math.max
import kotlin.math.roundToInt

class MediaException(message: String) : Exception(message)

data class StoredImage(val id: UUID, val contentType: String, val width: Int, val height: Int)

class MediaBytes(val contentType: String, val bytes: ByteArray)

/** How an upload is stored: logos keep transparency (PNG), photos are JPEG. */
enum class ImageKind(val maxSide: Int, val format: String, val contentType: String) {
    LOGO(512, "png", "image/png"),
    PHOTO(2048, "jpeg", "image/jpeg"),
}

/**
 * Stores uploaded images in the database. Every upload is decoded and re-encoded, so only real
 * images get in, metadata (EXIF, GPS location, camera details) is dropped, and the size is capped.
 * Accepted input: PNG, JPEG, GIF, BMP (what the JDK decodes). SVG is refused (it can carry scripts).
 */
class MediaStore(private val ds: DataSource) {

    fun putImage(owner: UUID?, input: InputStream, kind: ImageKind): StoredImage {
        val raw = readLimited(input, MAX_UPLOAD_BYTES)
        val image = decode(raw)
        val scaled = scaleDown(image, kind.maxSide, keepAlpha = kind == ImageKind.LOGO)
        val bytes = encode(scaled, kind)
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            c.prepareStatement(
                "INSERT INTO media (id, owner_id, content_type, width, height, bytes) VALUES (?, ?, ?, ?, ?, ?)",
            ).use { st ->
                st.setObject(1, id)
                st.setObject(2, owner)
                st.setString(3, kind.contentType)
                st.setInt(4, scaled.width)
                st.setInt(5, scaled.height)
                st.setBytes(6, bytes)
                st.executeUpdate()
            }
        }
        return StoredImage(id, kind.contentType, scaled.width, scaled.height)
    }

    fun get(id: UUID): MediaBytes? = ds.connection.use { c ->
        c.prepareStatement("SELECT content_type, bytes FROM media WHERE id = ?").use { st ->
            st.setObject(1, id)
            st.executeQuery().use { rs -> if (rs.next()) MediaBytes(rs.getString(1), rs.getBytes(2)) else null }
        }
    }

    fun delete(id: UUID) {
        ds.connection.use { c ->
            c.prepareStatement("DELETE FROM media WHERE id = ?").use { st -> st.setObject(1, id); st.executeUpdate() }
        }
    }

    private fun readLimited(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw MediaException("image is too large (max ${max / 1024 / 1024} MB)")
        }
        if (out.size() == 0) throw MediaException("empty upload")
        return out.toByteArray()
    }

    /** Checks the pixel size from the header before decoding, so a tiny file can't claim a huge image. */
    private fun decode(raw: ByteArray): BufferedImage {
        val stream = MemoryCacheImageInputStream(ByteArrayInputStream(raw))
        val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull()
            ?: throw MediaException("not a supported image (use PNG, JPEG or GIF)")
        try {
            reader.input = stream
            val w = reader.getWidth(0)
            val h = reader.getHeight(0)
            if (w <= 0 || h <= 0 || w.toLong() * h > MAX_PIXELS) throw MediaException("image dimensions are too large")
            return reader.read(0) ?: throw MediaException("could not read the image")
        } catch (e: MediaException) {
            throw e
        } catch (e: Exception) {
            throw MediaException("could not read the image")
        } finally {
            reader.dispose()
        }
    }

    private fun scaleDown(src: BufferedImage, maxSide: Int, keepAlpha: Boolean): BufferedImage {
        val f = minOf(1.0, maxSide.toDouble() / max(src.width, src.height))
        val w = max(1, (src.width * f).roundToInt())
        val h = max(1, (src.height * f).roundToInt())
        val out = BufferedImage(w, h, if (keepAlpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            if (!keepAlpha) { g.color = java.awt.Color.WHITE; g.fillRect(0, 0, w, h) }
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(src, 0, 0, w, h, null)
        } finally {
            g.dispose()
        }
        return out
    }

    private fun encode(img: BufferedImage, kind: ImageKind): ByteArray {
        val out = ByteArrayOutputStream()
        val writer = ImageIO.getImageWritersByFormatName(kind.format).next()
        ImageIO.createImageOutputStream(out).use { ios ->
            writer.output = ios
            val param = writer.defaultWriteParam
            if (kind == ImageKind.PHOTO) {
                param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                param.compressionQuality = 0.85f
            }
            writer.write(null, IIOImage(img, null, null), param)
        }
        writer.dispose()
        return out.toByteArray()
    }

    companion object {
        const val MAX_UPLOAD_BYTES = 15 * 1024 * 1024
        const val MAX_PIXELS = 50_000_000L
    }
}
