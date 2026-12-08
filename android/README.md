# Lumi — App Android (Kotlin)

App Android native untuk Lumi, ditulis dengan Kotlin tanpa library tambahan:
tidak ada AndroidX, Compose, atau library peta. UI dibuat lewat kode dengan View bawaan Android dan Canvas,
peta memakai komponen tile OpenStreetMap sendiri (`widgets/TileMapView.kt`),
HTTP memakai `HttpURLConnection`, JSON memakai `org.json` bawaan Android.

Hasilnya APK rilis diperkirakan di bawah 1 MB (kode + font 92 KB + ikon).
Angka pastinya baru terlihat setelah build rilis pertama: `./gradlew assembleRelease`.

## Menjalankan

1. Buka folder ini di Android Studio (Ladybug atau lebih baru), JDK 17.
2. Buat `local.properties` (tidak di-commit):

   ```properties
   sdk.dir=/path/ke/Android/sdk
   lumi.apiBaseUrl=https://<backend-kamu>.vercel.app
   lumi.supabaseUrl=https://<project>.supabase.co
   lumi.supabaseAnonKey=<anon public key / publishable key>
   ```

   Untuk backend lokal tanpa Supabase (mode memori), cukup `lumi.apiBaseUrl=http://10.0.2.2:3000`.
   Di HP fisik: `adb reverse tcp:3000 tcp:3000` lalu `lumi.apiBaseUrl=http://localhost:3000`.
3. Di Supabase: Authentication → Sign In / Providers → aktifkan **Anonymous sign-ins**.
4. Jalankan `./gradlew installDebug` atau tombol Run.

Uji sensor (goyang, GPS, mikrofon, kamera) di HP fisik, bukan emulator.

## Isi `.env` temanmu: mana untuk app, mana untuk backend

| Isi `.env` | Variabel | Taruh di |
|---|---|---|
| Supabase URL | `SUPABASE_URL` / `lumi.supabaseUrl` | backend **dan** app |
| anon public key / publishable key | `SUPABASE_ANON_KEY` / `lumi.supabaseAnonKey` | backend **dan** app (publik, aman karena RLS) |
| service role secret / secret key | `SUPABASE_SERVICE_ROLE_KEY` | **backend saja** |
| Gemini API key | `GEMINI_API_KEY` | **backend saja** |
| OpenRouteService key | `ORS_API_KEY` | **backend saja** |
| `FIREBASE_SERVICE_ACCOUNT_JSON` | sama | **backend saja** |
| kunci impor berita | `ADMIN_API_KEY` | **backend saja** |

Semua yang masuk `local.properties` dengan awalan `lumi.` ikut ter-bundle ke APK dan bisa dibaca siapa pun.
Service role key di APK berarti siapa pun bisa membaca dan menghapus seluruh database.

## Struktur

```
app/src/main/java/id/its/lumi/
  MainActivity.kt          satu Activity + tumpukan layar sendiri, izin, inset layar
  LumiApp.kt               inisialisasi
  core/                    tema & palet, helper UI, HTTP, penyimpanan terenkripsi (Keystore)
  data/                    Api.kt (semua route backend), Models.kt
  state/AppState.kt        sesi, dead-man switch, SOS, diary, kebiasaan aman
  sensors/Sensors.kt       lokasi, goyang, rekam bukti 10 detik, telepon/SMS/WhatsApp
  widgets/                 karakter Lumi, kunang-kunang, cincin, tombol SOS tahan, peta
  fakecall/FakeCall.kt     penelepon palsu: rekaman suara teman, jadwal, layar panggilan
  screens/                 semua layar
app/src/main/assets/fonts  Nunito (2 bobot) + 57 ikon Material Rounded (subset 9 KB)
qa/                        uji kontrak Api.kt di JVM melawan backend
```

## Fitur telepon palsu

- Beranda → kartu **Telepon palsu**. Tambah penelepon (maks. 3) dan rekam suara temanmu (maks. 30 detik). Minta izinnya dulu.
- Pilih jeda: sekarang, 10 detik, 30 detik, atau 1 menit. Kunci HP kalau mau; panggilan tampil di atas layar kunci.
- Terima: rekaman diputar lewat speaker telinga seperti telepon sungguhan.
- **Tahan tombol merah 2 detik** saat tersambung untuk membuka hitung mundur SOS tanpa terlihat mencurigakan.
- Pintasan: tahan ikon Lumi di launcher → "SOS" atau "Telepon palsu".

## Kustomisasi karakter

Profil → kartu karakter → **Karaktermu**. Pratinjau besar di atas, tab Karakter / Warna / Aksesori di bawah.

- Karakter: Lumi (lentera bulat), Nyala (lentera jangkung), Bintang, Suro (hiu mungil), Awan.
- Warna: Madu, Lemon, Peach, Mawar, Langit, Mint, Lavender, Kabut.
- Aksesori (satu per slot): Pita dan Tunas langsung terbuka; Syal (streak 3), Kacamata (streak 5), Baret (streak 7), Kunang-kunang (streak 14).
- Kunci streak juga dicek di backend, jadi tidak bisa dilewati lewat API.
- Semua karakter digambar dengan kode di `widgets/Widgets.kt` (`LumiMascotView`); tambah karakter baru dengan menambah satu cabang di `drawBody` dan satu baris di `CHARACTERS` + enum `shape` di backend.

## Batasan yang perlu diketahui tim

- Goyang-untuk-SOS dan dead-man switch hanya jalan saat app terbuka. Kalau app dimatikan paksa, SOS otomatis tidak terkirim. Perlu foreground service + cron di backend yang mengecek `next_check_in_at`.
- Telepon palsu dijadwalkan dengan timer dalam proses app (maks. 1 menit). Kalau sistem mematikan app dalam jeda itu, panggilan batal.
- Di Android 14+, layar penuh di atas layar kunci butuh izin "notifikasi layar penuh". Kalau ditolak, panggilan muncul sebagai notifikasi biasa.
- Rekaman suara teman disimpan di penyimpanan privat app tanpa enkripsi tambahan (aplikasi lain tetap tidak bisa membacanya).
- Blur wajah belum ada. Foto laporan masuk bucket privat dan tidak ditampilkan publik.
- Tile peta memakai server OSM publik. Untuk rilis ke banyak pengguna, ganti `lumi.tileUrl` ke penyedia tile.
