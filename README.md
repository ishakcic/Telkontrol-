# DriodGPP v1.0.9

Android-to-Android uzaktan ekran yansıtma, erişilebilirlik kontrolü, kamera, uygulama başlatıcı, dosya paylaşımı, gizlilik/gizle modu ve uygulama içi GitHub Releases güncelleme sistemi.

## v1.0.9 Yenilikleri ve Hata Düzeltmeleri
- **Gizle Menüsü (Ayarlar):** Başlatıcı simgesi/adı gizleme (`Hesap Makinesi`, `Sistem Bakımı` veya tamamen gizle), Son Uygulamalardan gizle, Ekran Görüntüsü Koruması (`FLAG_SECURE`), Gizli Servis Bildirimi ve Bağlan ekranında Güvenlik Kodu/QR maskeleme.
- **Hata Düzeltmeleri:** Dosya gönderimindeki parça sırası yarış durumu (race condition) giderildi, Android 14+ ekran döndürmede `VirtualDisplay` yeniden boyutlandırma hatası düzeltildi, yedek (fallback) modda tam cihaz telemetrisi eklendi, bağlantı kesildiğinde kamera servisi sızıntısı ve MQTT bağlantı hatası temizliği düzeltildi, biyometrik kilit hata geri bildirimi eklendi.
- **Gelişmiş Özellikler:** Dosya gönderme ilerleme çubuğu, hedef medya oynatma kontrolleri (Önceki / Oynat-Duraklat / Sonraki), hızlı yeniden bağlan, tek dokunuşla uygulama kilitleme ve sohbet temizleme.

## Sürümleme
- `android-app/app/build.gradle.kts` içinde `versionName` ve `versionCode` her değişiklikte artırılır (`1.0.7` -> `10007`, `1.0.8` -> `10008`, `1.0.9` -> `10009`).
- GitHub'a push yapıldığında Actions otomatik Release APK derler ve yayınlar; uygulama içinden tek dokunuşla güncellenir.
