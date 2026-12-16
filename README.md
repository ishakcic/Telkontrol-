# DriodGPP v2.2.5

Android-to-Android uzaktan ekran yansıtma, erişilebilirlik kontrolü, kamera, uygulama başlatıcı, dosya paylaşımı, gizlilik/gizle modu ve uygulama içi GitHub Releases güncelleme sistemi.

## v2.2.5 Yenilikleri ve Hata Düzeltmeleri
- **Otomatik Ekran Bağlantısı:** Manuel "Tam FPS Kontrol" katmanı tamamen kaldırıldı. Kontrolcü ve Server bağlandığında canlı WebRTC ekran yayını otomatik başlatılır; izin beklenirken veya kamera aktif değilken yedek ekran akışı kesintisiz devam eder.
- **WebRTC & MediaProjection Kararlılığı:** Siyah ekran/yedek mod çakışması giderildi (`remoteStreamExpected` + telemetri senkronizasyonu), `SurfaceViewRenderer` `key(eglCtx)` ile yeniden bağlantıda güvenli yenilenir hale getirildi, `ScreenCaptureService` gerçek ekran en-boy oranını koruyup 16 piksel hizalaması ve canlı döndürme takibi uygular.
- **Android 14/15 Arka Plan & Boot Güvenliği:** `TargetConnectionService` yalnızca ihtiyaç halinde `microphone` FGS tipini kullanır, `BootReceiver` Direct Boot kilidi açılmadan şifreli tercihlere erişmez, `AccountDirectoryClient` eski çevrimiçi kayıtları 90 sn sonra düşürür.
- **Rootlu Server Desteği:** Ayarlar > Sistem İzinleri altından tek tıkla `PROJECT_MEDIA` izni verilebilir.

## Sürümleme
- `android-app/app/build.gradle.kts` içinde `versionName` (`2.2.5`) ve `versionCode` (`20205`) tanımlıdır.
