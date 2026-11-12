package com.example.ai_assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import java.text.Normalizer

/** Tìm số điện thoại theo tên trong danh bạ (chỉ đọc khi người dùng đã cấp quyền). */
object Contacts {
    data class Match(val name: String, val number: String)
    private fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace("đ", "d").trim()

    fun granted(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun find(c: Context, query: String): List<Match> {
        if (!granted(c)) return emptyList()
        val q = plain(query); if (q.length < 2) return emptyList()
        val all = mutableListOf<Match>()
        c.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cur ->
            while (cur.moveToNext()) {
                val name = cur.getString(0) ?: continue; val number = cur.getString(1) ?: continue
                all += Match(name, number.replace(Regex("[^+\\d]"), ""))
            }
        }
        val exact = all.filter { plain(it.name) == q }
        val pool = exact.ifEmpty { all.filter { plain(it.name).split(' ').any { w -> w == q } || plain(it.name).contains(q) } }
        return pool.distinctBy { it.number }.distinctBy { it.name }.take(5)
    }
}
