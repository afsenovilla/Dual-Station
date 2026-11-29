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
