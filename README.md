# PrintMate

Lightweight, ad-free Android mobile printing app (Kotlin, Material 3) supporting **Wi-Fi**, **USB OTG**, and **Bluetooth** printers — including high-speed continuous A6 shipping label printing on **Xprinter XP-420B** using ZPL RLE compression.

## Features

- **Multi-Connection Printer Discovery**
  - **Wi-Fi / LAN**: Automatic mDNS / Bonjour discovery (`_ipp._tcp.`, `_ipps._tcp.`, `_pdl-datastream._tcp.`, `_printer._tcp.`) + manual IP/port setup with connection test.
  - **USB OTG**: Android USB Host API (`USB_CLASS_PRINTER` and generic thermal USB printers).
  - **Bluetooth**: Paired SPP RFCOMM thermal & label printers with Android 12+ runtime permissions.
- **Built-in Print Engines**
  - **ZPL II with ASCII Hex RLE Compression (`~DG000.GRF` + `^XG000.GRF`)**: Compresses A6 100×150mm shipping labels from ~120 KB down to ~8–15 KB for continuous multi-page printing over Bluetooth (tested on Xprinter XP-420B).
  - **TSPL / TSPL2**: 100×150mm (203 DPI) label printing with blank-margin trimming.
  - **CPCL**: 203 DPI label printing (`! 0 200 200 ...`).
  - **ESC/POS**: 58mm (384px) & 80mm (576px) thermal receipt printing with Floyd-Steinberg dithering and auto-cut.
  - **IPP / AirPrint (RFC 8010/8011)** & **Raw TCP 9100**: Direct PDF printing to Wi-Fi inkjet/laser printers.
  - **PCL 3/5 Raster**: Monochrome raster printing for legacy USB/LAN printers.
- **Content Sources & System Integration**
  - Print **PDF documents** (multi-page `PdfRenderer` + page range), **Photos/Images** (multi-select), **Web pages** (built-in WebView), and **Text / Thermal Receipts**.
  - Supports **Open with → PrintMate** (`ACTION_VIEW`) and **Share → PrintMate** (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`) for PDFs, images, and text.
  - Registers as an Android **System PrintService** (*Settings → Connected Devices → Printing*).
  - Live Print Preview with A6, A5, A4, Letter, Legal, 4×6, 58mm, 80mm, and 100×150mm Thermal paper sizes, copies, orientation, color mode, and scaling.

## Build

Requirements: JDK 11+, Android SDK (API 34), Gradle 7.6.4.

```bash
gradle assembleDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`
