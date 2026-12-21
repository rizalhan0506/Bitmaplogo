package id.logobitmap

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private var source: Bitmap? = null
    private var result: Bitmap? = null
    private var updating = false
    private var generation = 0

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refresh() }

    private lateinit var imgPreview: ImageView
    private lateinit var tvInfo: TextView
    private lateinit var etWidth: EditText
    private lateinit var etHeight: EditText
    private lateinit var cbLock: CheckBox
    private lateinit var cbInvert: CheckBox
    private lateinit var rbDither: RadioButton
    private lateinit var seek: SeekBar
    private lateinit var tvThreshold: TextView

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { loadImage(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        imgPreview = findViewById(R.id.imgPreview)
        tvInfo = findViewById(R.id.tvInfo)
        etWidth = findViewById(R.id.etWidth)
        etHeight = findViewById(R.id.etHeight)
        cbLock = findViewById(R.id.cbLock)
        cbInvert = findViewById(R.id.cbInvert)
        rbDither = findViewById(R.id.rbDither)
        seek = findViewById(R.id.seekThreshold)
        tvThreshold = findViewById(R.id.tvThreshold)

        findViewById<Button>(R.id.btnPick).setOnClickListener { picker.launch("image/*") }
        findViewById<Button>(R.id.btnSaveBmp).setOnClickListener { save(true) }
        findViewById<Button>(R.id.btnSavePng).setOnClickListener { save(false) }

        etWidth.addTextChangedListener(watcher {
            if (!updating && cbLock.isChecked) {
                val s = source
                val w = etWidth.text.toString().toIntOrNull()
                if (s != null && w != null && w > 0) {
                    updating = true
                    etHeight.setText(max(1, (w * s.height.toFloat() / s.width).roundToInt()).toString())
                    updating = false
                }
            }
            scheduleRefresh()
        })
        etHeight.addTextChangedListener(watcher {
            if (!updating && cbLock.isChecked) {
                val s = source
                val h = etHeight.text.toString().toIntOrNull()
                if (s != null && h != null && h > 0) {
                    updating = true
                    etWidth.setText(max(1, (h * s.width.toFloat() / s.height).roundToInt()).toString())
                    updating = false
                }
            }
            scheduleRefresh()
        })

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                tvThreshold.text = "Ambang: $p"
                scheduleRefresh()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        cbInvert.setOnCheckedChangeListener { _, _ -> scheduleRefresh() }
        rbDither.setOnCheckedChangeListener { _, _ -> scheduleRefresh() }
    }

    private fun watcher(onChange: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) = onChange()
    }

    private fun loadImage(uri: Uri) {
        try {
            val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val m = max(info.size.width, info.size.height)
                if (m > 2048) {
                    val f = 2048f / m
                    decoder.setTargetSize(
                        (info.size.width * f).roundToInt(),
                        (info.size.height * f).roundToInt()
                    )
                }
            }
            source = bmp
            updating = true
            val w = minOf(bmp.width, 256)
            etWidth.setText(w.toString())
            etHeight.setText(max(1, (w * bmp.height.toFloat() / bmp.width).roundToInt()).toString())
            updating = false
            refresh()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka gambar: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun scheduleRefresh() {
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, 150)
    }

    private fun refresh() {
        val src = source ?: return
        val w = etWidth.text.toString().toIntOrNull()
        val h = etHeight.text.toString().toIntOrNull()
        if (w == null || h == null || w !in 1..4096 || h !in 1..4096) {
            tvInfo.text = "Isi lebar dan tinggi (1 - 4096 dot)"
            return
        }
        val mode = if (rbDither.isChecked) BitmapConverter.Mode.DITHER else BitmapConverter.Mode.THRESHOLD
        val threshold = seek.progress
        val invert = cbInvert.isChecked
        val my = ++generation

        executor.execute {
            val out = BitmapConverter.convert(src, w, h, threshold, mode, invert)
            runOnUiThread {
                if (my == generation) {
                    result = out
                    val d = BitmapDrawable(resources, out)
                    d.isFilterBitmap = false // tampilkan dot apa adanya (tajam)
                    imgPreview.setImageDrawable(d)
                    tvInfo.text = "Hasil: $w x $h dot"
                }
            }
        }
    }

    private fun save(asBmp: Boolean) {
        val bmp = result
        if (bmp == null) {
            Toast.makeText(this, "Pilih gambar dulu", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val bytes: ByteArray
            val mime: String
            val ext: String
            if (asBmp) {
                bytes = BitmapConverter.toBmp1(bmp)
                mime = "image/bmp"
                ext = "bmp"
            } else {
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
                bytes = bos.toByteArray()
                mime = "image/png"
                ext = "png"
            }
            val name = "logo_${bmp.width}x${bmp.height}_${System.currentTimeMillis() / 1000}.$ext"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/LogoBitmap")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Tidak bisa membuat file")
            contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
            Toast.makeText(this, "Tersimpan di Pictures/LogoBitmap/$name", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal menyimpan: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }
}
