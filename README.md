# DriodGPP v1.1.2

Android-to-Android uzaktan ekran yansıtma, erişilebilirlik kontrolü, kamera, uygulama başlatıcı, dosya paylaşımı, gizlilik/gizle modu ve uygulama içi GitHub Releases güncelleme sistemi.

## v1.1.2 Yenilikleri ve Hata Düzeltmeleri
- **Otomatik Kanal Bulma ve Sunucu Failover:** Kontrol uygulaması, Server hangi MQTT sunucusunda (`HiveMQ`, `EMQX`, `Mosquitto`) olursa olsun kanalları otomatik tarayıp bağlanır ve son çalışan kanalı hatırlar. Server tarafında bağlantı kesilirse veya bir sunucu erişilemezse otomatik olarak çalışan diğer kanala geçer.
- **Her Zaman Hazır Server:** `TargetConnectionService` WakeLock yenilemesi (4 saatlik zaman aşımı düzeltildi), ağ değişimi izleme (`onAvailable` / `onCapabilitiesChanged`), görev yöneticisinden kapatılsa bile otomatik yeniden başlatma (`onTaskRemoved` + `AlarmManager`) ve `QUICKBOOT_POWERON` desteği eklendi.
- **Dokunma ve Hareket Düzeltmeleri:** `LiveMirror` bileşeninde her yeni ekran karesi geldiğinde devam eden dokunma/kaydırma/yakınlaştırma hareketinin iptal olması hatası giderildi; `RemoteControlAccessibilityService` tam ekran sınırları (`WindowMetrics`) ile gezinme çubuğu kayması ve `onInterrupt` kopması düzeltildi.
- **Kararlılık ve Bellek Sızıntısı Giderimi:** `ScreenCaptureService` `ImageReader` kapatma yarış durumu, `CameraCaptureHelper` çift temizlik yarış durumu ve YUV stride düzeltmesi, `TargetCommandHelper` boş/eksik dosya gönderim yanıtı, `MainActivity` callback bellek sızıntıları ve dosya gönderim zaman aşımı eklendi.

## Sürümleme
- `android-app/app/build.gradle.kts` içinde `versionName` ve `versionCode` her değişiklikte artırılır (`1.1.1` -> `10101`, `1.1.2` -> `10102`).
- GitHub'a push yapıldığında Actions otomatik Release APK derler ve yayınlar; uygulama içinden tek dokunuşla güncellenir.
