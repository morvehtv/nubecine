# MorvehTV – App Android (WebView)

Cliente Android para https://morvehtv.es/.

## Compilar sin Android Studio
1. Sube todo el contenido de esta carpeta a un repositorio de GitHub (rama `main`).
2. Ve a la pestaña **Actions** → workflow **Build APK** (se lanza solo con cada push, o pulsa *Run workflow*).
3. Al terminar, abre la ejecución y descarga el artifact **MorvehTV-debug** (zip con `app-debug.apk`).

## Android TV / TV Box
- Aparece en el launcher de TV (LEANBACK_LAUNCHER + banner `drawable-xhdpi/tv_banner.png`).
- Navegación con la cruceta del mando: flechas para moverse, OK para entrar, Atrás para volver, Play/Pausa para el vídeo.
- Instalación en TV Box: copia el APK a un USB o usa "Send Files to TV" / Downloader e instálalo.
