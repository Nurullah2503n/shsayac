# Kilometre Sayacı & GPS Hız Ölçer (KM/S) — v1.3.2

Android cihazlar için GPS tabanlı dijital hız, hız limiti uyarısı, sesli uyarı, yolculuk geçmişi, GPX dışa aktarma ve harita üzerinde gidilen rota göstergesi sunan uygulama.

## Düzeltmeler & Özellikler (v1.3.2)
- **GPX XML Kaçış Düzeltmesi:** `MainActivity.kt` içindeki `exportRouteToGpx()` fonksiyonunda XML tırnak kaçışları (`\"`) temizlendi; derleme hatası giderildi.
- **Yolculuk Geçmişi Listesi:** Tamamlanan veya sıfırlanan yolculukların mesafe, maksimum hız, ortalama hız, süre ve tarih/saat bilgisiyle uygulama içinde listelenmesi ve incelenmesi.
- **GPX Rota Dışa Aktarma:** Kaydedilen GPS rotasının standart `.gpx` dosyası olarak cihaz depolamasına (`Downloads/KmhSpeedometer`) aktarılması.
- **Başlangıç & Güncel Konum İşaretçileri + Sesli Hız Limiti Uyarısı:** Hız limiti uyarısı (görsel, titreşim ve Türkçe TTS), haritada başlangıç ve güncel konum işaretçileri, `ORTALA` butonu ve GPS hassasiyet/rakım bilgisi aktif.
