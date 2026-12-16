# DriodGPP v2.1.7

Android-to-Android uzaktan ekran yansıtma, erişilebilirlik kontrolü, kamera, uygulama başlatıcı, dosya paylaşımı, gizlilik/gizle modu ve uygulama içi GitHub Releases güncelleme sistemi.

## v2.1.7 Yenilikleri ve Hata Düzeltmeleri
- **WebRTC & Kamera Kararlılığı:** `CallGuard` artık uygulamanın kendi WebRTC ses kanalını (`MODE_IN_COMMUNICATION`) harici telefon görüşmesi sanıp kamerayı/FPS'i kesmiyor; yalnızca gerçek hücresel aramalar ve WhatsApp/Telegram arama bildirimleri algılanıyor.
- **Renderer Bellek Sızıntısı ve Titreme Giderimi:** `SurfaceViewRenderer` `DisposableEffect(Unit)` ile yaşam döngüsüne bağlandı, `eglCtx` gecikmeli hazır olduğunda güvenli `init()` eklendi ve her recomposition'da `removeSink`/`addSink` tekrarı kaldırıldı. Ekran/kamera durdurulduğunda `VIDEO_STOPPED` sinyaliyle izleyici ekranı temizlenir.
- **Hedef Servis Tekilleştirme & Ölü Kod Temizliği:** Hedef modunda tüm sinyalleşme ve komut yürütmesi yalnızca `TargetConnectionService` üzerinden yönetilir; `MainActivity` içindeki çakışan bağlantı ve ulaşılamayan kod blokları kaldırıldı. "Zil" susturma butonu artık `TargetConnectionService` zilini doğrudan durdurur.
- **MQTT & BrokerProbe İyileştirmeleri:** Her yeniden bağlantıda benzersiz `clientId` üretilerek oturum çakışması giderildi. Kayıtlı cihaz çevrimiçi kontrolü onay diyaloğu tetiklemeyen hafif `PROBE`/`PROBE_ACK` protokolüne geçirildi ve `BrokerProbe.close()` bloklanmadan kapatılır hale getirildi.
- **Dosya Aktarımı & Bellek Güvenliği:** `FILE_DONE` erken geldiğinde indirme artık zaman aşımına düşmüyor; parçalar `ByteArrayOutputStream` ara kopyası olmadan doğrudan akışla (`FileSaver.saveFromChunks`) diske yazılıyor.
- **Güvenlik & İzin Temizliği:** `CryptoBox` PBKDF2 iterasyonu artırıldı, `SecurePrefs` anahtar deposu hatasında düz metin kaydetmeyi durdurdu, biyometrik kilit donanım kontrolü eklendi, `MANAGE_EXTERNAL_STORAGE` yalnızca `server` manifestine taşındı ve gereksiz izinler ve eski kalıntılar temizlendi.

## Sürümleme
- `android-app/app/build.gradle.kts` içinde `versionName` (`2.1.7`) ve `versionCode` (`20107`) tanımlıdır.
- GitHub'a push yapıldığında Actions otomatik Release APK derler ve yayınlar; uygulama içinden tek dokunuşla güncellenir.
