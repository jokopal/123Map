# 123Map Roadmap: menuju "established"

Diperbarui 2026-12-07. Ini acuan pengembangan sampai 123Map mapan. Dasar faktanya ada di
[`docs/research/2026-12-07-roadmap-security-release.md`](research/2026-12-07-roadmap-security-release.md), dan setiap klaim di sana
punya sumber resmi.

Status: ✅ selesai · 🔜 berikutnya · ⏳ antre · ⏸ ditahan · ❌ ditolak.

**Sudah rilis (v1.0.0, 2026-12-07):**
- **R1, inti survei:** GNSS/RTK, NTRIP, proyek, stakeout, impor/ekspor, CRS, peta offline.
- **R2:** kamera lapangan.
- **R5a, navigasi AR:** daftar Nearby, jarak maju/samping, lingkaran 3 m, ikuti jalur.
- **Pendukung:** default English dan pengecek update GitHub.

---

## 0. Keputusan dasar: open-core (dipilih pemilik, 2026-12-07)

**Masalah:** pemilik berencana memonetisasi 123Map lewat langganan. Repo publik dan GPL, sehingga vibe coder lain mudah meniru fitur dan
cara kerjanya.

**Fakta yang membatasi:**
- Fitur dan alur selalu bisa ditiru hanya dengan memakai aplikasinya. Tidak ada teknologi yang mencegah itu.
- Kode v1.0.0 sudah GPL dan publik untuk selamanya.
- Obfuscation tidak menyembunyikan apa pun selama source-nya terbuka. OWASP MASVS menyebutnya sekadar "defense-in-depth".

| Jalan | Isi | Hasil |
|---|---|---|
| **A. Open-core** ✅ dipilih | Inti GPL tetap publik. Nilai berbayar ada di **layanan server**, **data**, dan **modul premium di repo privat** (khusus build Play/GitHub) | F-Droid tetap jalan. Clone hanya mendapat versi gratis karena nilai berbayar ada di server |
| B. Tutup total | Repo privat, lisensi proprietary mulai v1.1 | v1.0.0 tetap bisa di-fork, F-Droid gugur, kepercayaan pengguna turun |
| C. GPL penuh | Jual APK, donasi, jasa | Pendapatan kecil dan mudah disaingi |

**Pembagian gratis dan berbayar (usulan builder, bisa digeser):**

| Gratis (GPL, publik) | Berbayar (server dan modul privat) |
|---|---|
| Semua fitur survei offline: GNSS/RTK/NTRIP, layer, impor/ekspor, stakeout, AR, kamera | Cloud sync dan backup proyek otomatis |
| Backup zip manual | Tim R3 *online* lewat relay server (tim offline P2P tetap gratis) |
| Basemap online/offline dari sumber bebas | Paket data terkurasi: geoid lokal, template instansi, daftar caster CORS |
| | Laporan PDF bermerek dan ekspor batch |
| | Dukungan prioritas |

**Konsekuensi yang wajib dikerjakan:**
- CLA untuk kontributor luar, supaya pemilik tetap boleh menjual modul premium.
- Merek dagang "123Map" beserta logonya.
- Tanpa rahasia di APK: semua kunci API dan logika berbayar ada di server.

---

## 1. Milestone

Urutannya menuju establish. Setiap milestone punya syarat lulus. Milestone berikutnya dimulai setelah syarat itu terpenuhi.

### M0 · v1.0.x: Stabil di lapangan 🔜 (Des 2026)

| # | Item | Syarat lulus |
|---|---|---|
| 0.1 | Uji HP rilis: `docs/testing/2026-12-07-v1.0.0-uji-rilis.md` serta T2–T5 | Semua butir (HP) lulus di Samsung A36 |
| 0.2 | RTK sungguhan: receiver + NTRIP, rekam titik FIX | Fix FIX tercapai, dan reconnect setelah force-stop jalan |
| 0.3 | Hasil ekspor diperiksa di QGIS, Google Earth, ArcGIS Field Maps | Posisi, atribut, dan CRS benar |
| 0.4 | **Peringatan NTRIP plaintext** di UI, serta opsi TLS untuk caster yang mendukung ✅ v1.1.0 | Pengguna tahu password dan posisinya terkirim tanpa enkripsi |
| 0.5 | R8 aktif (`isMinifyEnabled = true` + keep rules) | Rilis R8 lulus checklist 0.1 |
| 0.6 | Keputusan `allowBackup` | Ditulis di spec |
| 0.7 | Cek area download untuk OSM (`isOsmTileServer`): OSMF melarang unduh offline dari tile.openstreetmap.org ✅ | Unduh area OSM diblokir |

### M1 · v1.1: Tiga saluran rilis 🔜 (Jan 2027)

| # | Item | Syarat lulus |
|---|---|---|
| 1.1 | **Build flavor** `github` / `fdroid` / `play`. Pengecek update **hanya ada** di `github` | `fdroid` dan `play` tidak memuat kode update |
| 1.2 | `fdroid`: reproducible build. Pakai build-tools 34 untuk apksigner, `dependenciesInfo { includeInApk = false }`, tanpa baseline profile dulu | Dua build bersih menghasilkan byte identik |
| 1.3 | Fastlane metadata: `fastlane/metadata/android/{en-US,id}/` berisi deskripsi, screenshot, dan changelog | — |
| 1.4 | Kebijakan privasi (halaman GitHub Pages) | URL publik |
| 1.5 | Daftarkan package dan sidik jari kunci di **Android developer verification**. Sudah wajib di Indonesia sejak 30 Sep 2026 | Terdaftar |
| 1.6 | Satu kunci tanda tangan untuk semua saluran. Di Play: **upload kunci sendiri** sebelum open testing | Sidik jari sama di GitHub, F-Droid, dan Play |

### M2 · v1.2: Melengkapi fitur inti ⏳ (Feb–Mar 2027)

Item dari PRD yang belum dibangun:

| ID | Fitur | Prio |
|---|---|---|
| G-01 | Receiver **Bluetooth LE** dan **UDP** ✅ v1.1.0 | S |
| C-12 | **Snapping** ke vertex yang sudah ada ✅ v1.1.0 | C → S |
| G-08 | **Rekam data mentah** receiver untuk post-processing ✅ v1.1.0 | C |
| E-01 | **Ekspor DXF** ✅ | S |
| E-05 | **Laporan PDF**: titik, koordinat, akurasi, atribut. Versi bermerek masuk premium ✅ v1.1.0 (versi polos) | C |
| I-08 | Format GDAL tambahan (FlatGeobuf, MapInfo TAB) ✅ v1.1.0: FlatGeobuf dan MIF/MID. TAB biner belum | C |
| — | Batas foreground service `dataSync` 6 jam per 24 jam untuk unduh area: tangani `onTimeout` ✅ | M |

### M3 · v1.3: Performa dan hemat baterai ⏳ (Mar 2027)

| # | Item | Dasar |
|---|---|---|
| 3.1 | **Matikan GNSS HP** saat receiver eksternal (BT/USB/TCP) aktif | Hemat daya terbesar |
| 3.2 | Interval dan jarak minimum rekam track bisa dipilih, plus `maxUpdateDelay` saat layar mati (`LocationRequestCompat`) | Panduan battery location |
| 3.3 | Sensor: AR `GAME`, heading/kamera `UI`. Semua di-unregister saat pause, dan pengumpulan data terikat lifecycle | sensors_overview |
| 3.4 | Compose: status GNSS, koordinat, dan overlay AR dibaca di lambda draw/layout, bukan di komposisi | compose/performance |
| 3.5 | CameraX hanya Preview + ImageCapture (tanpa ImageAnalysis) | camerax/architecture |
| 3.6 | Batas cache ambient MapLibre (`setMaximumAmbientCacheSize`) | OfflineManager |
| 3.7 | Uji Doze: `adb shell dumpsys deviceidle force-idle` saat rekam track dan NTRIP. Hanya tautkan ke pengaturan baterai **kalau terbukti perlu** | doze-standby |
| 3.8 | Macrobenchmark: startup, buka proyek berisi 10.000 fitur, frame time peta. **Baseline profile** baru dipasang setelah 1.2 terbukti deterministik | baselineprofiles |
| 3.9 | Target: cold start < 1,5 s di A36, 0 frame > 32 ms saat menggeser peta 10k fitur, rekam track 8 jam dengan baterai turun < 25% (receiver BT) | — |

### M4 · v1.4: Google Play produksi ⏳ (Feb–Apr 2027)

Lihat CTA §4. Gerbang terpanjang adalah **12 penguji × 14 hari** closed test, lalu review sekitar 7 hari.

### M5 · v2.0: Premium (open-core) ⏳ (Q2–Q3 2027)

| # | Item |
|---|---|
| 5.1 | Repo privat `123Map-premium`: modul Gradle yang dimuat hanya oleh flavor `play` dan `github` |
| 5.2 | Server: akun, cloud sync dan backup, relay tim. Hosting kecil (Cloudflare Workers/R2 atau sejenisnya). Mulai ada permukaan web, jadi alat DAST mulai relevan (§3) |
| 5.3 | Pembayaran: **Google Play Billing** di flavor `play` (Play melarang mengarahkan pembeli ke pembayaran luar). Untuk GitHub: checkout web lokal (Xendit/Midtrans) dengan lisensi per akun |
| 5.4 | CLA bot di repo publik, dan merek dagang 123Map terdaftar di DJKI |
| 5.5 | Build F-Droid tetap tanpa klien premium, supaya tidak kena anti-feature NonFreeNet |

### M6: Rilis lanjutan ⏸

| Rilis | Isi |
|---|---|
| R3 | Tim offline: cari partner lewat BLE, data lewat Wi-Fi Direct, posisi anggota di peta, tanpa server. ✅ v1.1.0 lewat Wi-Fi/hotspot yang sama (DNS-SD + TCP). BLE/Wi-Fi Direct belum |
| R4 | Traveler, tracker, edu: mode sederhana, statistik perjalanan, mode belajar |
| R5b | **Foto 360°** sebagai opsi tombol kamera: pilih Foto atau 360°, jepret, lalu dialog foto muncul setelah shutter. Juga **video AR** dengan overlay dan jejak GPX/CSV. Diganti di v1.1.0 dengan **foto UBST**: satu titik, empat foto menghadap Utara, Timur, Selatan, Barat dengan tag arah. Foto 360° dan video AR tidak dibuat |

---

## 2. Definisi "established"

| Ukuran | Target |
|---|---|
| Tersedia di | GitHub Releases + **F-Droid** + **Google Play** |
| Crash-free users | ≥ 99,5% (dari laporan crash opt-in dan Play Vitals) |
| Rating Play | ≥ 4,4 dengan minimal 100 ulasan |
| Pengguna aktif bulanan | 1.000 |
| Pelanggan premium | 50 berbayar, dengan churn < 5% per bulan |
| Keamanan | 0 temuan high/critical terbuka. Semua alat "Adopt" (§3) jalan di CI |
| Rilis | Minimal sebulan sekali, changelog rapi, build F-Droid reproducible |

---

## 3. Track keamanan

### 3.1 Anti-clone dan anti-reverse-engineering (prioritas pemilik)

| Prioritas | Langkah | Kenapa |
|---|---|---|
| 1 | **Nilai berbayar di server** (M5) | Kode server tidak pernah sampai ke tangan peniru |
| 2 | **Modul premium di repo privat**, ditambah R8 penuh | Logika premium tidak ikut repo publik |
| 3 | **Integritas rilis**: satu kunci, reproducible build F-Droid, GitHub artifact attestations, checksum SHA-256, registrasi developer verification | Pengguna bisa memastikan APK yang dipasang asli dari 123Map |
| 4 | **Merek dagang** 123Map + aturan merek di README | Clone boleh menyalin kode GPL, tapi tidak boleh memakai nama dan logo |
| 5 | **Tanpa rahasia di APK** | Rahasia di dalam APK pasti bisa dibongkar |
| ⏸ | **BLA (Blind LLM Agents)**, `qybaihe/bla`, MIT | **Ditolak untuk APK publik:** source-nya sudah terbuka di GitHub; DEX shield untuk Android belum terverifikasi; re-sign APK belum didukung; hasil acaknya merusak verifikasi byte-identik F-Droid; menurut README pembuatnya sendiri, agent uji "still reconstructed the functionality in all hardened runs". **Dipantau** untuk modul premium tertutup di M5, setelah DEX shield-nya terverifikasi dan kompatibel dengan Play App Signing |

### 3.2 Alat yang dipakai

| Alat | Status | Dipakai untuk | Kapan |
|---|---|---|---|
| Android Lint | ✅ Adopt (sudah) | Pemeriksaan statis termasuk security, serta lib native 16 KB | Setiap push |
| **TruffleHog** | 🔜 Adopt | Secret di riwayat git (`--results=verified,unknown`) | Setiap push |
| **gitleaks** | 🔜 Adopt | Pre-commit hook lokal | Setiap commit |
| **CodeQL** (java-kotlin) | 🔜 Adopt | SAST, gratis untuk repo publik | Setiap PR |
| **mobsfscan** / **MobSF** | 🔜 Adopt | SAST khusus mobile (SARIF), plus scan APK setiap rilis | PR / rilis |
| **Dependabot** + dependency-submission | 🔜 Adopt | Celah dan versi dependency Gradle | Mingguan |
| **OSV-Scanner** | 🔜 Adopt (setelah `gradle.lockfile`) | SCA | Setiap push |
| **Claude Code Security Review** | 🔜 Adopt | Review PR (hanya PR tepercaya), plus `/security-review` sebelum rilis | PR / rilis |
| Trivy | ⏳ Trial | Hanya Dockerfile dan image build. **Pin ke SHA**: tag action-nya pernah dibajak (GHSA-69fq-xp46-6x23) | Bulanan |
| ClamAV | ⏳ Trial | Jaga-jaga terhadap APK rilis yang tercemar | Rilis |
| OpenAI Codex Security | ⏳ Trial | Review AI kedua (kalau dapat akses "Codex for OSS") | Rilis besar |
| Cloudflare `security-audit-skill` | ⏳ Trial | Audit mendalam manual dengan Claude Code | Per kuartal |
| NVIDIA SkillSpector | ⏳ Trial | Scan skill dan MCP di **PC developer** yang menyimpan kunci rilis | Bulanan |
| Semgrep | ⏳ Opsional | Pengganti CodeQL kalau perlu aturan kustom | — |
| Strix, Nuclei | ⏸ | Butuh permukaan web dan API. Dibuka lagi di **M5** saat server ada | M5 |
| Microsoft PyRIT | ❌ Skip | Untuk red-teaming LLM, sedangkan 123Map tidak punya fitur LLM | — |

### 3.3 Hardening

| # | Item | Status |
|---|---|---|
| S1 | CI: pin semua action ke **commit SHA**, plus blok `permissions:` dengan izin minimal | 🔜 M0 |
| S2 | NTRIP: peringatan plaintext dan opsi TLS (lihat 0.4) | ✅ v1.1.0 |
| S3 | Password NTRIP di Android Keystore dan dikecualikan dari backup | ✅ |
| S4 | Komponen exported, intent filter, FileProvider: audit dengan checklist MASVS | ⏳ M1 |
| S5 | Kunci rilis disimpan di 2 cadangan offline. Di CI hanya lewat secret terenkripsi, dan hanya kalau rilis memang dibangun di CI | 🔜 |
| S6 | `SECURITY.md` dan GitHub private vulnerability reporting | ✅ / aktifkan di Settings |
| S7 | Checklist OWASP MASVS L1 dijalankan sebelum v1.4 Play | ⏳ |

---

## 4. CTA rilis

### 4.1 F-Droid (target: Jan 2027)
- [ ] Flavor `fdroid` tanpa pengecek update (1.1)
- [ ] Reproducible build: dua build bersih byte-identik dengan build-tools 34 (1.2)
- [ ] Fastlane metadata en-US dan id (1.3)
- [ ] Merge request ke `fdroiddata`: `metadata/app.map123.yml` dengan `Binaries` + `AllowedAPKSigningKeys` supaya F-Droid memakai APK bertanda tangan pemilik
- [ ] Jawab review. App terbit 24–48 jam setelah MR di-merge
- [ ] Badge "Get it on F-Droid" di README
- [ ] Sambil menunggu: pertimbangkan IzzyOnDroid (belum diverifikasi)

### 4.2 Google Play (target: produksi Apr 2027)
- [ ] Akun developer personal (USD 25) dan verifikasi identitas
- [ ] Flavor `play`: **AAB**, tanpa pengecek update maupun unduh APK (kebijakan Device and Network Abuse)
- [ ] Play App Signing dengan **kunci sendiri** (1.6)
- [ ] Data safety: lokasi (dipakai di perangkat, GGA ke caster pilihan pengguna), foto, laporan crash opt-in. Plus URL kebijakan privasi
- [ ] Deklarasi foreground service `location` dan `dataSync`, masing-masing dengan video demo
- [ ] Deklarasi **lokasi presisi**: wajib mulai **27 Jan 2027**
- [ ] Cek mock location (`ACCESS_MOCK_LOCATION`). Belum ada halaman kebijakan khusus, jadi jelaskan di deklarasi
- [ ] Cek **16 KB page size** (`zipalign -c -P 16 -v 4`). Wajib untuk update mulai **1 Feb 2027**. MapLibre 11.13.5 sudah OK, usb-serial perlu dicek
- [ ] Closed test: **≥ 12 penguji aktif selama 14 hari berturut-turut**. Rekrut dari komunitas surveyor dan GIS
- [ ] Ajukan produksi. Review sekitar 7 hari
- [ ] Listing: ikon 512, feature graphic, 4–8 screenshot, deskripsi en/id
- [ ] Badge "Get it on Google Play" di README

### 4.3 GitHub Releases (sudah jalan)
- [x] v1.0.0 dengan APK bertanda tangan, checksum, dan pengecek update di dalam aplikasi
- [ ] Tambah GitHub artifact attestations dan job rilis CI (opsional)

---

## 5. Kalender ringkas

| Bulan | Fokus |
|---|---|
| Des 2026 | M0 uji lapangan, R8, peringatan NTRIP, hardening CI |
| Jan 2027 | M1 flavor, reproducible build, submit F-Droid, mulai closed test Play, deklarasi lokasi presisi sebelum 27 Jan |
| Feb 2027 | Cek 16 KB sebelum 1 Feb, M2 fitur inti, closed test Play selesai |
| Mar 2027 | M3 performa dan baterai, M4 Play produksi |
| Q2–Q3 2027 | M5 premium: server, billing, CLA, merek |
| Setelah itu | R3 / R4 / R5b sesuai permintaan pengguna |
