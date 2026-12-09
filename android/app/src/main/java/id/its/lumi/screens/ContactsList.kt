package id.its.lumi.screens

import android.app.AlertDialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import id.its.lumi.MainActivity
import id.its.lumi.R
import id.its.lumi.Screen
import id.its.lumi.core.Btn
import id.its.lumi.core.C
import id.its.lumi.core.Fonts
import id.its.lumi.core.Ic
import id.its.lumi.core.MATCH
import id.its.lumi.core.T
import id.its.lumi.core.button
import id.its.lumi.core.lp
import id.its.lumi.core.text
import id.its.lumi.core.toast
import id.its.lumi.core.vbox
import id.its.lumi.data.Contact
import id.its.lumi.state.AppState

/**
 * Adapter ListView kontak darurat (materi P05): satu template baris (res/layout/item_kontak.xml)
 * dipakai ulang untuk tiap kontak. ViewHolder menyimpan referensi view supaya findViewById
 * tidak diulang setiap kali baris didaur ulang saat menggulir.
 */
class ContactsAdapter(ctx: Context, items: MutableList<Contact>) : ArrayAdapter<Contact>(ctx, R.layout.item_kontak, items) {

    private class ViewHolder(row: View) {
        val avatar: TextView = row.findViewById(R.id.tv_avatar)
        val nama: TextView = row.findViewById(R.id.tv_nama)
        val noHp: TextView = row.findViewById(R.id.tv_no_hp)
        val ubah: TextView = row.findViewById(R.id.tv_ubah)
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_kontak, parent, false).also { v ->
            v.tag = ViewHolder(v).apply {
                // Font app ada di assets, jadi dipasang dari kode (sekali per baris baru).
                avatar.typeface = Fonts.icons; avatar.text = Ic.PERSON
                ubah.typeface = Fonts.icons; ubah.text = Ic.CHEVRON_RIGHT
                nama.typeface = Fonts.bold
                noHp.typeface = Fonts.regular
            }
        }
        val h = row.tag as ViewHolder
        val c = getItem(position)!!
        h.nama.text = c.name
        h.noHp.text = c.phone
        row.contentDescription = "${c.name}, ${c.phone}. Ketuk untuk mengubah atau menghapus."
        return row
    }
}

/** Kelola kontak darurat: ListView + ArrayAdapter, tambah/ubah lewat AlertDialog, data di SQLite + server. */
class ContactsScreen(act: MainActivity) : Screen(act) {
    private val items = ArrayList<Contact>()
    private lateinit var adapter: ContactsAdapter
    private lateinit var addBtn: View
    private lateinit var info: TextView
    private val onChange = { reload() }

    override fun build(): View = act.run {
        adapter = ContactsAdapter(this, items)
        val list = ListView(this).apply {
            this.adapter = this@ContactsScreen.adapter
            divider = null
            dividerHeight = 0
            selector = android.graphics.drawable.ColorDrawable(0) // efek tekan dari kartu, bukan kotak abu-abu
            setOnItemClickListener { _, _, pos, _ -> openDialog(items[pos]) }
            setOnItemLongClickListener { _, _, pos, _ -> askDelete(items[pos]); true }
        }
        info = text("", T.SMALL, C.MUTED)
        addBtn = button("Tambah kontak", Btn.OUTLINE, Ic.ADD) { openDialog(null) }
        vbox {
            setBackgroundColor(C.BG)
            addView(topBar("Kontak darurat"))
            addView(vbox(24, 0) {
                addView(info.lp(bottom = 8))
                addView(list.lp(MATCH, 0, 1f))
                addView(addBtn.lp(top = 8, bottom = 24))
            }.lp(MATCH, 0, 1f))
        }.also { reload() }
    }

    override fun onShow() { AppState.listen(onChange); reload() }
    override fun onHide() { AppState.unlisten(onChange) }

    /** Read: isi ListView dari daftar kontak (yang dibaca dari SQLite). */
    private fun reload() {
        if (!::adapter.isInitialized) return
        items.clear()
        items.addAll(AppState.contacts)
        adapter.notifyDataSetChanged()
        val full = items.size >= AppState.MAX_CONTACTS
        addBtn.visibility = if (full) View.GONE else View.VISIBLE
        info.text = "Ketuk kontak untuk mengubah atau menghapus. Tersimpan di HP, jadi tetap bisa dipakai saat tidak ada internet." +
            if (full) " Maksimal ${AppState.MAX_CONTACTS} kontak." else ""
    }

    /** Create / Update: formulir dari res/layout/dialog_kontak.xml di dalam AlertDialog. */
    private fun openDialog(existing: Contact?) {
        val form = LayoutInflater.from(act).inflate(R.layout.dialog_kontak, null)
        val nama = form.findViewById<EditText>(R.id.et_nama).apply { typeface = Fonts.regular }
        val noHp = form.findViewById<EditText>(R.id.et_no_hp).apply { typeface = Fonts.regular }
        if (existing != null) { nama.setText(existing.name); noHp.setText(existing.phone) }

        val b = AlertDialog.Builder(act)
            .setTitle(if (existing == null) "Tambah kontak darurat" else "Ubah kontak")
            .setView(form)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan", null) // dipasang ulang di bawah supaya dialog tidak tertutup saat isian salah
        if (existing != null) b.setNeutralButton("Hapus") { _, _ -> askDelete(existing) }
        val d = b.create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val n = nama.text.toString().trim()
                val p = noHp.text.toString().trim()
                if (n.isEmpty()) {
                    nama.error = "Nama wajib diisi"
                } else if (!PHONE.matches(p)) {
                    noHp.error = "Nomor HP 8-20 angka"
                } else {
                    it.isEnabled = false
                    val done: (String?) -> Unit = { err ->
                        it.isEnabled = true
                        if (err != null) act.toast(err) else { d.dismiss(); act.toast("Kontak tersimpan.") }
                    }
                    if (existing == null) AppState.addContact(Contact(n, p), done)
                    else AppState.updateContact(existing.copy(name = n, phone = p), done)
                }
            }
        }
        d.show()
        d.lumiStyle()
    }

    /** Delete */
    private fun askDelete(c: Contact) {
        confirm("Hapus ${c.name}?", "${c.phone} tidak akan dihubungi lagi saat SOS.", "Hapus", danger = true) {
            AppState.deleteContact(c) { err -> act.toast(err ?: "Kontak dihapus.") }
        }
    }

    private companion object { val PHONE = Regex("^\\+?[0-9 \\-]{8,20}$") }
}
