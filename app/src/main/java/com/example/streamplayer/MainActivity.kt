package com.example.streamplayer

import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("p", MODE_PRIVATE) }
    private val uaList = listOf("Default", "Chrome Android", "Chrome Desktop", "VLC")
    private val schemeList = listOf("widevine", "playready", "clearkey")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val fields = mapOf(
            "url" to findViewById<EditText>(R.id.url),
            "cookie" to findViewById<EditText>(R.id.cookie),
            "referer" to findViewById<EditText>(R.id.referer),
            "origin" to findViewById<EditText>(R.id.origin),
            "license" to findViewById<EditText>(R.id.license),
        )
        val ua = findViewById<MaterialAutoCompleteTextView>(R.id.ua)
        val scheme = findViewById<MaterialAutoCompleteTextView>(R.id.scheme)

        fields.forEach { (k, v) -> v.setText(prefs.getString(k, "")) }
        ua.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1, uaList))
        scheme.setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1, schemeList))
        ua.setText(prefs.getString("ua", uaList[0]), false)
        scheme.setText(prefs.getString("scheme", schemeList[0]), false)

        intent?.data?.let { fields["url"]?.setText(it.toString()) }

        findViewById<FloatingActionButton>(R.id.play).setOnClickListener {
            val url = fields["url"]!!.text.toString().trim()
            if (url.isEmpty()) {
                Toast.makeText(this, "Enter a stream URL", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val e = prefs.edit()
            fields.forEach { (k, v) -> e.putString(k, v.text.toString().trim()) }
            e.putString("ua", ua.text.toString()).putString("scheme", scheme.text.toString()).apply()

            startActivity(Intent(this, PlayerActivity::class.java).apply {
                fields.forEach { (k, v) -> putExtra(k, v.text.toString().trim()) }
                putExtra("ua", ua.text.toString())
                putExtra("scheme", scheme.text.toString())
            })
        }
    }
}
