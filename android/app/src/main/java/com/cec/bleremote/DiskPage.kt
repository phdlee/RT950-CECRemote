package com.cec.bleremote

/* DiskPage.kt - disk0 over Bluetooth (CECBridge: 0x3500 listing, 0x3556 reads, DD FCREATE / FAPPEND / FCLOSE / FDELETE).
   SSTV first: a photo from the gallery or the camera is cropped to 240 x 192 and stored as the SSTV app's "sstv/pcNNNN.ssi"
   (its TX source list shows it); pictures on the radio come down as .ssi and are shown / saved as PNG on the phone.
   Downloads are cached on the phone, so a picture is fetched once. */

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.ByteArrayOutputStream
import java.io.File

class DiskPage(private val a: MainActivity) : Page {
    private val u = a.u
    override val view: View
    private val gallery = GridLayout(a).apply { columnCount = 3 }
    private val files = u.col()
    private val sum = u.text("", 13f, C.SUB)
    private var disk: Dock.Disk? = null
    private var loaded = false
    private val cacheDir = File(a.cacheDir, "ssi").apply { mkdirs() }

    init {
        val root = u.col(14)
        root.addView(u.title("disk0"))
        val r = u.row()
        r.addView(u.button("Photo", Ui.B.PRIMARY) { pickPhoto() }, u.wlp(1f, 0))
        r.addView(u.button("Camera", Ui.B.PRIMARY) { camera() }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        r.addView(u.button("Refresh", Ui.B.SOFT) { refresh() }, u.wlp(1f).apply { leftMargin = u.dp(8) })
        root.addView(r, u.lp(bottom = 10))
        root.addView(sum, u.lp(bottom = 4))
        root.addView(u.section("SSTV pictures"))
        root.addView(gallery, u.lp(bottom = 6))
        root.addView(u.section("All files"))
        root.addView(files)
        root.addView(u.button("Upload a file…", Ui.B.GHOST) { uploadFile() }, u.lp(top = 6))
        view = u.scroll(root)
        render()
    }
    override fun onShow() { if (!loaded && a.link.online) refresh() }
    override fun onOnline() { loaded = false; if (view.isAttachedToWindow) refresh() }

    fun refresh(after: (() -> Unit)? = null) {
        a.link.job("Reading disk0", { j -> j.dock.disk { i, n -> j.progress("Reading disk0", i, n) } },
            { d -> disk = d; loaded = true; render(); after?.invoke() }, { a.toast(it) })
    }
    private fun pics() = disk?.files?.filter { it.name.startsWith("sstv/") && it.name.endsWith(".ssi") } ?: emptyList()
    private fun cached(f: Dock.DiskFile) = File(cacheDir, f.name.replace('/', '_') + "_" + f.size)

    private fun render() {
        gallery.removeAllViews(); files.removeAllViews()
        val d = disk
        if (d == null) { sum.text = if (a.link.online) "Reading…" else "Connect to the radio to see disk0."; return }
        sum.text = "${d.files.size} files · ${d.free / 1024} KB free of ${d.total / 1024} KB"
        val w = (a.resources.displayMetrics.widthPixels - u.dp(28 + 12)) / 3
        val pics = pics().reversed()
        if (pics.isEmpty()) gallery.addView(u.text("No SSTV pictures yet.", 13f, C.DIM))
        for (f in pics) {
            val tile = FrameLayout(a).apply { background = u.round(C.CARD2, 10, C.LINE) }
            val c = cached(f)
            if (c.exists()) try { tile.addView(ImageView(a).apply { setImageBitmap(Ssi.decode(c.readBytes())); scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true }) } catch (_: Exception) {}
            else tile.addView(u.text("↓\n" + f.name.removePrefix("sstv/").removeSuffix(".ssi"), 12f, C.SUB).apply { gravity = android.view.Gravity.CENTER })
            tile.addView(u.text(f.name.removePrefix("sstv/").removeSuffix(".ssi"), 10f, C.TEXT).apply { setPadding(u.dp(5), u.dp(2), u.dp(5), u.dp(2)); setBackgroundColor(0x88000000.toInt()) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM or android.view.Gravity.START))
            tile.setOnClickListener { openPic(f) }
            gallery.addView(tile, GridLayout.LayoutParams().apply { width = w; height = w * 192 / 240; setMargins(u.dp(2), u.dp(2), u.dp(2), u.dp(2)) })
        }
        for (f in d.files.sortedBy { it.name.lowercase() }) {
            files.addView(u.item(f.name, listOf(f.utc, typeName(f.type), if (f.flags and 1 != 0) "LZ4" else "").filter { it.isNotEmpty() }.joinToString("  ·  "), size(f.size), C.SUB) { fileActions(f) })
        }
    }
    private fun size(n: Long) = if (n >= 1024) "${(n + 512) / 1024} KB" else "$n B"
    private fun typeName(t: Int) = when (t) { 1 -> "recording"; 2 -> "data"; 3 -> "music"; 4 -> "font"; 5 -> "TLE"; 6 -> "SW list"
        7 -> "folders"; 8 -> "satinfo"; 9 -> "repeaters"; 10 -> "places"; 11 -> "CW"; 12 -> "freq db"; 13 -> "FM list"; else -> if (t >= 16) "app" else "$t" }
    private fun mins(bytes: Long, bps: Int) = maxOf(1L, (bytes / bps + 59) / 60)

    /* ---------------- a picture on the radio ---------------- */
    private fun openPic(f: Dock.DiskFile) {
        val c = cached(f)
        if (c.exists()) { viewer(f, c.readBytes()); return }
        u.confirm(f.name, "Download from the radio (${size(f.size)}, about ${mins(f.size, 250)} min)?", "Download") {
            val t0 = System.currentTimeMillis()
            a.link.job("Downloading ${f.name}", { j -> j.dock.download(f.id, f.size) { j.progress("Downloading ${f.name}", it, f.size.toInt()) } }, { b ->
                a.log("download ${f.name}: ${b.size} B in ${(System.currentTimeMillis() - t0) / 1000} s")
                if (b.size.toLong() != f.size) { a.toast("Incomplete: ${b.size} of ${f.size} bytes"); return@job }
                c.writeBytes(b); render(); viewer(f, b)
            }, { a.toast(it) })
        }
    }
    private fun viewer(f: Dock.DiskFile, b: ByteArray) {
        val bm = try { Ssi.decode(b) } catch (e: Exception) { a.toast(e.message ?: ""); return }
        val box = u.col(10)
        box.addView(ImageView(a).apply { setImageBitmap(Bitmap.createScaledBitmap(bm, bm.width * 4, bm.height * 4, false)); adjustViewBounds = true })
        val hdr = if (b.size >= 32) { val f10 = Dock.u32(b, 16); if (f10 in 1..99999999) Channel.mhz(f10) + " MHz" else "" } else ""
        box.addView(u.text("${f.name}  ·  ${f.utc}  ${hdr}", 12f, C.SUB).apply { setPadding(0, u.dp(8), 0, 0) })
        u.dialog().setView(box).setPositiveButton("Save to phone") { _, _ -> savePng(bm, f.name.removePrefix("sstv/").removeSuffix(".ssi")) }
            .setNeutralButton("Delete on radio") { _, _ -> deleteFile(f) }.setNegativeButton("Close", null).show()
    }
    private fun savePng(bm: Bitmap, name: String) {
        val out = ByteArrayOutputStream(); bm.compress(Bitmap.CompressFormat.PNG, 100, out)
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val v = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, "sstv_$name.png"); put(MediaStore.Images.Media.MIME_TYPE, "image/png"); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CEC Remote") }
                val uri = a.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                a.contentResolver.openOutputStream(uri)!!.use { it.write(out.toByteArray()) }
                a.toast("Saved to Pictures/CEC Remote")
            } catch (e: Exception) { a.toast(e.message ?: "") }
        } else a.saveFile("sstv_$name.png", "image/png", out.toByteArray())
    }

    /* ---------------- other files ---------------- */
    private fun fileActions(f: Dock.DiskFile) {
        val items = arrayOf("Download to phone", "Delete on radio")
        u.dialog().setTitle(f.name).setItems(items) { _, w ->
            if (w == 0) u.confirm(f.name, "Download ${size(f.size)} (about ${mins(f.size, 250)} min)?", "Download") {
                a.link.job("Downloading ${f.name}", { j -> j.dock.download(f.id, f.size) { j.progress("Downloading ${f.name}", it, f.size.toInt()) } },
                    { b -> if (f.name.endsWith(".ssi")) cached(f).writeBytes(b); a.saveFile(f.name.substringAfterLast('/'), "application/octet-stream", b) }, { a.toast(it) })
            } else deleteFile(f)
        }.setNegativeButton("Close", null).show()
    }
    private fun deleteFile(f: Dock.DiskFile) {
        u.confirm("Delete ${f.name}?", "The file is removed from the radio's disk0.", "Delete", true) {
            a.link.job("Deleting", { j -> j.dock.deleteFile(f.name) }, { cached(f).delete(); refresh() }, { a.toast(it) })
        }
    }
    private fun uploadFile() {
        a.openFile("*/*") { _, b, name ->
            u.input("Name on disk0 (folder/name, 28 characters)", "name", name.take(28)) { nm ->
                if (nm.isEmpty() || nm.length > 27) { a.toast("1 .. 27 characters"); return@input }
                val type = when { nm == "sats.tle" -> 5; nm == "swlist.db" -> 6; nm == "satinfo.db" -> 8; nm == "repeaters.db" -> 9; nm == "places.db" -> 10
                    nm.endsWith(".cw") -> 11; nm == "freq.fdb" -> 12; nm == "fmlist.db" -> 13; nm.endsWith(".ssi") -> 16; else -> 2 }
                send(nm, type, b)
            }
        }
    }
    private fun send(nm: String, type: Int, b: ByteArray, after: (() -> Unit)? = null) {
        u.confirm("Upload", "$nm (${size(b.size.toLong())}) to the radio's disk0, about ${mins(b.size.toLong(), 300)} min.", "Upload") {
            val t0 = System.currentTimeMillis()
            a.link.job("Uploading $nm", { j -> j.dock.upload(nm, type, b) { j.progress("Uploading $nm", it, b.size) } }, {
                a.log("upload $nm: ${b.size} B in ${(System.currentTimeMillis() - t0) / 1000} s")
                a.toast("Uploaded: $nm"); after?.invoke(); refresh()
            }, { a.toast("Upload failed: $it") })
        }
    }

    /* ---------------- a photo to the radio ---------------- */
    private fun pickPhoto() {
        a.forResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)) { it?.data?.let { uri -> crop(uri) } }
    }
    private fun camera() {
        val f = File(a.cacheDir, "camera.jpg"); f.delete()
        val uri = Uri.parse("content://${CamProvider.AUTH}/camera.jpg")
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        a.forResult(i) { r -> if (r != null && f.exists() && f.length() > 0) crop(Uri.fromFile(f)) else if (r != null) a.toast("The camera gave no picture") }
    }
    private fun load(uri: Uri): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        a.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var s = 1; while (o.outWidth / (s * 2) >= 1200 && o.outHeight / (s * 2) >= 960) s *= 2
        val bm = a.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) } ?: return null
        val rot = try { a.contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } ?: 1 } catch (_: Exception) { 1 }
        val deg = when (rot) { ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f }
        return if (deg == 0f) bm else Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, Matrix().apply { postRotate(deg) }, true)
    }
    private fun crop(uri: Uri) {
        val bm = try { load(uri) } catch (e: Exception) { a.toast(e.message ?: ""); null } ?: return
        val box = u.col(6)
        box.addView(u.text("Drag and pinch: the frame is what the radio sends (240 x 192).", 12.5f, C.SUB).apply { setPadding(u.dp(8), 0, u.dp(8), u.dp(6)) })
        val cv = CropView(a); cv.bitmap = bm
        box.addView(cv, u.lp(h = u.dp(360)))
        u.dialog().setTitle("SSTV picture").setView(box).setPositiveButton("Next") { _, _ -> cv.crop()?.let { preview(it) } }.setNegativeButton("Cancel", null).show()
    }
    private fun preview(c: Bitmap) {
        if (!a.link.online) { a.toast("Connect to the radio first"); return }
        if (disk == null) { refresh { preview(c) }; return }               /* the next free pcNNNN needs the list: a same name would replace a picture */
        val ssi = Ssi.encode(c, System.currentTimeMillis())
        val shown = Ssi.decode(ssi)
        val box = u.col(10)
        box.addView(ImageView(a).apply { setImageBitmap(Bitmap.createScaledBitmap(shown, 960, 768, false)); adjustViewBounds = true })
        val next = (pics().mapNotNull { Regex("""sstv/pc(\d+)\.ssi""").find(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0) + 1
        val name = String.format("sstv/pc%04d.ssi", next)
        box.addView(u.text("As the radio stores it: $name, ${ssi.size / 1024} KB. The SSTV app's TX page lists it as a source.", 12.5f, C.SUB).apply { setPadding(0, u.dp(8), 0, 0) })
        u.dialog().setTitle("Preview").setView(box).setPositiveButton("Upload") { _, _ ->
            if (!a.link.online) { a.toast("Connect to the radio first"); return@setPositiveButton }
            send(name, 16, ssi) { File(cacheDir, name.replace('/', '_') + "_" + ssi.size).writeBytes(ssi) }
        }.setNegativeButton("Cancel", null).show()
    }
}
