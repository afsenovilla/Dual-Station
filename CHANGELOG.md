# Changelog

Formato basado en [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/); versiones [SemVer](https://semver.org/lang/es/).

## Canales y numeración

- La versión base está en `VERSION` (p. ej. `0.1.0`).
- Cada push a una rama de desarrollo publica una **beta**: `v<VERSION>-beta.<N>`, donde `N` es el número de
  compilación de CI y también el `versionCode` del APK (siempre creciente, para que Android acepte la
  actualización).
- Una etiqueta `v<VERSION>` publica una versión **estable** con ese mismo esquema de `versionCode`.
- Para preparar una versión nueva: sube `VERSION`, añade su sección aquí y etiqueta.

## [Sin publicar]

### Añadido
- **Profundidad de sprites y 2D** (activada por defecto): sprites, rectángulos, líneas y polígonos 2D toman
  profundidad de su orden de dibujo (lo primero, al fondo; lo último, delante; series de sprites con la misma
  profundidad), como en el port de Tombi! para 3DS. Antes quedaban en el plano de la pantalla, lo que en
  juegos 2,5D daba pistas de profundidad contradictorias.
- **Cierres nativos del emulador**: un manejador de señales guarda la señal, la dirección y la pila
  (`lib.so+0xOFFSET`); si un juego se cierra de golpe, al volver a la biblioteca sale solo el informe con QR,
  esa pila y el registro previo al cierre. Cada release incluye las librerías con símbolos para traducir las
  direcciones a funciones y líneas.
- **Informe de diagnóstico** en el menú de pausa y como botón «Diagnóstico» en la biblioteca: registro reciente del núcleo y del frontend, ajustes, BIOS y
  juego, como QR y texto, para cuelgues o fallos que no cierran la app.
- **Modo compatible (sin 3D)** en Ajustes → Sistema: solo las opciones imprescindibles del frontend y el
  resto por defecto de SwanStation (sin PGXP), para descartar que un fallo venga de las opciones de Dual-Station.

### Corregido
- **Sin sonido**: el flujo de AAudio muere al cambiar el modo HDMI (p. ej. a 50 Hz en juegos PAL) o el
  dispositivo de audio, y no se reabría. Ahora se reabre solo, y los fallos de audio quedan en el registro.
- **Cierre (SIGSEGV) al dibujar el primer polígono 3D** con el modo Lado a lado 3D (Kula World justo tras el
  aviso de copyright, basura en Tombi!): al resincronizar el ojo derecho se vaciaba el lote de vértices y no
  se volvía a reservar espacio para el polígono en curso (`GPU_HW::LoadVertices`, escritura en puntero nulo).
- Las opciones del núcleo de una partida anterior ya no se arrastran a la siguiente.
- El informe de cierre incluye un **código QR** con el informe comprimido: basta una foto de la tele para
  enviarlo (`tools/readqr.py` lo descodifica).
- Los atajos del mando se ven en la app: entrada «Atajos del mando» en el menú de pausa y recordatorio
  «Select + Start: menú y atajos» al empezar.
- **Carpeta de BIOS**: se elige una carpeta y se usa automáticamente la BIOS de la región de cada juego
  (detección por firma del núcleo). Las BIOS nuevas de la carpeta se recogen al abrir la app.
- Informe de cierres: las excepciones Java se guardan en `Android/data/com.dualstation/files/crash.txt`
  (traza completa con causas, versión, dispositivo y pantallas) y se muestran al abrir la app con un botón
  para compartirlas.
- Ajuste **Salida → Pantalla de salida**: automática, pantalla del dispositivo o una pantalla concreta.

### Corregido
- Patrón de calibración: separaciones más pequeñas (−20/0/+14/+28 px) para que la diafonía de las teles 3D
  activas moleste menos; el texto indicaba Select+Y en vez de Select+□.
- No se cambia el modo HDMI si la salida ya está a 1080p y a la frecuencia adecuada (±0,5 Hz); antes se
  forzaba 59,94 → 60 Hz sin necesidad. Nuevo ajuste para desactivar el cambio de modo por completo.
- El aviso de versión nueva ahora comprueba cada vez que se abre la app (antes, como mucho cada 6 horas, y
  contaba también las comprobaciones fallidas).
- El diálogo del informe de cierre se maneja con la cruceta en Android TV.
- Android 11 (Nvidia Shield): la app se cerraba al abrir el patrón 3D o un juego (NullPointerException en
  `Window.getInsetsController()` llamado antes de `setContentView`).
- AYN Thor: la segunda pantalla de la consola también es una pantalla de "presentación" y podía elegirse
  en lugar del HDMI. En modo automático solo se usa una pantalla si se llama HDMI/DP/USB/externa, si se ha
  conectado con la app abierta o si tiene un modo 16:9 de TV sin nombre de pantalla interna.
- Un fallo al abrir la imagen en la pantalla externa ya no cierra la app: se registra y se usa la pantalla
  del dispositivo.

## 0.1.0 (betas)

### Añadido
- Núcleo SwanStation (GPL-3.0) con estéreo real: profundidad por vértice con PGXP, una VRAM por ojo,
  disparidad 0 para HUD/sprites/FMV, segunda pasada omitida en fotogramas sin profundidad.
- Salida Half Side-by-Side 1920×1080 con pillarbox calculado sobre la imagen completa.
- Salida por HDMI con `Presentation` (AYN Thor) a 1080p, 50 Hz opcional para PAL; en Android TV se pide 1080p
  a la propia pantalla.
- Modos 2D / SBS con el mismo fotograma / SBS 3D, patrón de calibración, ajustes de separación, intensidad,
  convergencia e intercambio de ojos, y atajos con Select.
- Biblioteca por SAF o con navegador propio (Android TV), importación de BIOS, estados y tarjetas de memoria.
- Interfaz manejable con la cruceta para Android TV; el mando a distancia solo controla los menús.
- Releases automáticas y aviso de actualizaciones con instalación desde la app.
