# 123Map: Layout layar utama ala SW Maps (desain singkat)

- Tanggal: 2026-11-27. Status: **diganti 2026-11-29** oleh PRD 8.1 ("Buku ukur + roda sudut").
- Mengubah: PRD bagian 8.1 (layar utama). Bar aksi bawah diganti tombol bulat ✎.

## Maksud
Pemilik ingin layar utama tertata seperti SW Maps (acuan: screenshot SW Maps milik pemilik). Yang direplikasi adalah **pola tata letak**, bukan identitas: nama, logo, ikon, dan warna tetap milik 123Map (clean-room, PRD prinsip 5.5).

## Tata letak
```
┌──────────────────────────────────────────┐
│ [ikon] 123Map                ◈   ⟿REC  ⋮ │ bar atas: nama app + proyek aktif · Layer · Rekam track · Menu
│        Belum ada proyek                  │
├────┬────┬──────────────┬─────────────────┤
│ ⊥  │ ☁  │ 🛰  33(28)   │ ΔH: 3.8 m       │ strip GNSS (ketuk → detail GNSS, T2)
│    │    │  [SINGLE]    │ ΔV: 4.2 m       │ receiver · NTRIP · satelit terlihat(dipakai)+fix · akurasi
├────┴────┴──────────────┴─────────────────┤
│ [◎] lokasi saya                          │
│ [🔍] cari                                │
│ [📷+] foto berlokasi        PETA         │
│                                    ( ✎ ) │ tombol utama rekam/edit
│ [📏] ukur jarak                     [+]  │
│ [📐] ukur luas  ├─1000 km─┤ [↻] [⛶] [−]  │ skala · utara · ke data · zoom
│ © OpenStreetMap contributors  (i)        │
└──────────────────────────────────────────┘
```

## Perilaku
- **Berfungsi sekarang:** zoom +/−, utara (bearing 0), "ke data" (sementara terbang ke Indonesia −2.5, 118.0, zoom 4), skala jarak dinamis, dan strip GNSS menampilkan "—" tanpa receiver.
- **Belum berfungsi** (lokasi saya, cari, foto, layer, REC, menu, ukur jarak/luas, ✎): saat diketuk muncul snackbar "Tersedia di tahap berikutnya" / "Coming in a later stage".
- **Bug diperbaiki:** peta kini terbuka di Indonesia. Kamera default ditulis di style (`center`, `zoom`) dan diterapkan lagi setelah style dimuat.
- **Logo MapLibre disembunyikan** (lisensi BSD tidak mewajibkan logo). Tombol atribusi (i) tetap ada, dan teks "© OpenStreetMap contributors" tetap selalu terlihat.

## Keputusan builder
- Ikon dari Material Symbols (`material-icons-extended`, Apache-2.0).
- Warna utama sementara teal tua `#00695C` (bukan biru SW Maps), sampai desain pemilik masuk lewat token.
- Format akurasi: 3 desimal bila < 1 m (RTK), 1 desimal bila ≥ 1 m.
- Skala: nilai 1-2-5 × 10ⁿ, panjang bar maksimal 100 dp, satuan metrik (pilihan satuan U-02 menyusul).
- Label fix tetap berupa badge berwarna (lebih terbaca di bawah matahari), dengan uji kontras WCAG yang tetap berlaku.

## Pendekatan
Satu pendekatan yang masuk akal: Compose overlay di atas `MapView` (MapLibre) dengan antarmuka perintah peta (`MapCommands`) dan info kamera (`CameraInfo`). Alternatif lain (memakai widget bawaan MapLibre seperti kompas atau skala plugin) ditolak karena tidak bisa ditata seperti acuan dan tidak bisa diuji di JVM.
