# DriodGPP v2.2.6

Android-to-Android uzaktan ekran yansıtma, erişilebilirlik kontrolü, kamera, uygulama başlatıcı, dosya paylaşımı, gizlilik/gizle modu ve uygulama içi GitHub Releases güncelleme sistemi.

## v2.2.6 Yenilikleri ve Hata Düzeltmeleri
- **Sessiz Server Modu:** Server cihazda otomatik `MediaProjection` izin penceresi ve arka plan ekran paylaşımı bildirimi tamamen kaldırıldı; Erişilebilirlik üzerinden Yedek Mod sessizce çalışır, canlı WebRTC yayını yalnızca Server üzerinden manuel başlatılır.
- **Ölü Kod Temizliği:** Kullanılmayan `autoScreenPrompted`, `autoShareRequested`, `uiAutoStartScreenShareHandler`, `triggerAutoScreenShare()`, `promptScreenShareFromBackground()`, `SCREEN_SHARE_WAIT_APPROVAL` ve eski sürüm yorumları temizlendi.
- **Sabit Release İmzalama:** `driodgpp-release.jks` ile her derlemede aynı imza üretilerek uygulama içi güncellemelerde imza çakışması giderildi.
- **WebRTC & Android 14/15 Kararlılığı:** `SurfaceViewRenderer` `key(eglCtx)` + `rendererLock` koruması, 16 piksel hizalama, canlı döndürme takibi, `microphone` FGS güvenli geçişi, Direct Boot koruması ve `AccountDirectoryClient` 90 sn eski kayıt temizliği aktiftir.

## Sürümleme
- `android-app/app/build.gradle.kts` içinde `versionName` (`2.2.6`) ve `versionCode` (`20206`) tanımlıdır.
