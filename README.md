# WaEnhancer Auto-Patch Builder (`Rhdevs71/wawa`)

Repository ringan (~0,5 MB) untuk memantau rilis terbaru **WaEnhancer** (`Waenhancer-Dev/WaEnhancer`), otomatis menyuntikkan seluruh fitur kustom Anda, mengompilasi APK (WhatsApp & WhatsApp Business), lalu mempublikasikannya ke **GitHub Releases**.

---

## 1. Cara Upload / Push ke GitHub (`Rhdevs71/wawa`)

Buka PowerShell di dalam folder `WaEnhancer-AutoPatch/`, lalu jalankan:

```powershell
git init -b main
git add .
git commit -m "Initial WaEnhancer auto-patch builder"
git remote add origin https://github.com/Rhdevs71/wawa.git
git push -u origin main
```

Setelah di-push:
- GitHub Actions akan **otomatis mengecek update setiap 6 jam sekali**.
- Anda juga bisa memicu build kapan saja lewat tab **Actions → Auto Patch & Build WaEnhancer → Run workflow**.

---

## 2. Setup Signing Permanen (WAJIB agar selalu bisa Update di HP)

Tanpa keystore permanen, GitHub Actions setiap run baru akan memakai debug keystore yang berbeda-beda — sehingga di HP nanti gagal update (*signature mismatch*).

### Langkah A — Buat keystore 1 kali saja di PC
```powershell
keytool -genkeypair -v -keystore my-wae.jks -keyalg RSA -keysize 2048 -validity 10000 -alias wae
```
*(Simpan file `my-wae.jks` dan password-nya baik-baik. Jangan pernah di-upload ke repo!)*

### Langkah B — Ubah keystore ke Base64
```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("my-wae.jks")) | Set-Clipboard
```

### Langkah C — Masukkan ke GitHub Secrets
Buka `https://github.com/Rhdevs71/wawa/settings/secrets/actions` → **New repository secret**, tambahkan 4 secret berikut:

| Nama Secret | Isi |
| :--- | :--- |
| `KEY_STORE` | Hasil base64 dari Langkah B (tinggal `Ctrl+V`) |
| `KEY_STORE_PASSWORD` | Password keystore Anda |
| `ALIAS` | `wae` (atau alias yang Anda pilih) |
| `KEY_PASSWORD` | Password key Anda |

> **Catatan:** Untuk pertama kali beralih ke keystore baru, backup pengaturan di WaEnhancer → uninstall versi lama → install APK dari GitHub Releases. Setelah itu, **semua update berikutnya tinggal timpa langsung tanpa uninstall!**

---

## 3. Opsi Manual Run (`workflow_dispatch`)

Di tab **Actions → Auto Patch & Build WaEnhancer → Run workflow**, Anda bisa memilih:
- **`track`**: `releases` (pantau rilis resmi) atau `master` (pantau commit terbaru).
- **`ref`**: Kosongkan untuk otomatis terbaru, atau isi tag/commit spesifik (misal `1.7.1-xxxxxxxx`).
- **`flavor`**: `both` (WhatsApp + Business), `whatsapp`, atau `business`.
- **`build_type`**: `debug` (default, aman dari R8 stripping pada hook refleksi) atau `release`.
- **`force`**: Centang jika ingin build ulang tag yang sudah pernah terbit.

---

## 4. Apa yang Terjadi Jika Update Upstream Mengubah Kode Inti?

Jika suatu saat ada update WaEnhancer besar yang bikin kompilasi gagal, GitHub Actions akan otomatis membuat **GitHub Issue** di repo ini lengkap dengan link log error agar Anda langsung tahu (via notifikasi email GitHub) dan bisa memperbaiki patcher-nya.
