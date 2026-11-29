# Dual-Station

Emulador de PlayStation para Android que saca los juegos en **3D estereoscópico real** en formato
**Half Side-by-Side (HSBS) a 1920×1080**, pensado para una tele 3D activa (probado como objetivo:
Samsung UE48H6200 + gafas SSG-5100GB) conectada por HDMI a un **AYN Thor**.

- Una sola pantalla de salida: lo que se ve es lo que sale por HDMI. Si hay pantalla externa, el juego va
  por ella (`Presentation`/`DisplayManager`) y la pantalla de la consola queda para el menú y el estado.
  Si no la hay, el juego sale por la pantalla del dispositivo.
- La profundidad se recupera con **PGXP**: cada vértice proyectado por el GTE conserva su Z, y cada ojo
  se dibuja con un desplazamiento horizontal según esa profundidad. HUD, menús, sprites y FMV quedan en el
  plano de la pantalla (disparidad 0, idénticos en ambos ojos).

Detalles técnicos en [docs/STEREO.md](docs/STEREO.md).

## Estado

| Hito | Estado |
|---|---|
| 1. Compila y arranca un juego (mono) | Código listo, el APK se compila en CI (GitHub Actions). **Falta probarlo en el Thor.** |
| 2. Salida a pantalla externa a 1080p | Hecho: Presentation + modo de pantalla 1920×1080 (60 Hz, o 50 Hz para PAL) |
| 3. SBS con el mismo fotograma en ambos ojos | Hecho: modo "Lado a lado (mismo fotograma)" |
| 4. Patrón de calibración | Hecho: menú principal → "Patrón 3D" |
| 5. Estéreo real con la profundidad de PGXP | Hecho en el renderizador OpenGL ES. Faltan pruebas con juegos reales |
| 6. Ajustes e interfaz | Ajustes 3D, atajos de mando, estados, tarjetas de memoria |

No hay ningún entorno con GPU Android en el que yo pueda ejecutarlo, así que **todo lo que hay en pantalla
está por verificar en tu hardware**. Ver "Primera prueba" más abajo.

## Base: SwanStation (GPL-3.0)

`core/` es [SwanStation](https://github.com/libretro/swanstation) (commit `631f0fb`), un fork GPL-3.0 de
DuckStation anterior a su cambio de licencia, con parches marcados con `Dual-Station` en el código.

Por qué esta base:
- **DuckStation no**: desde 2024 su licencia es CC BY-NC-ND y no permite distribuir forks.
- SwanStation tiene el renderizador por hardware OpenGL ES 3 y el PGXP más maduros de las opciones GPL, y ya
  compila para Android arm64 (es un core de libretro que RetroArch distribuye para Android).
- Beetle PSX HW también tiene PGXP, pero su renderizador GL es más antiguo y el de Vulkan es mucho más
  complejo de duplicar por ojo. PCSX-Redux no tiene una ruta madura a Android.
- Es el camino con menos riesgo hasta el primer fotograma SBS: el core se usa tal cual a través de la API de
  libretro, con un frontend Android propio y mínimo (`android/`), sin RetroArch.

Todo el proyecto es GPL-3.0 (ver `LICENSE`).

## Descargar

Las versiones están en **[Releases](https://github.com/afsenovilla/Dual-Station/releases)**:
- Cada push a una rama de desarrollo publica una **beta** (pre-release) `vX.Y.Z-beta.N`, con el APK
  `Dual-Station-…-arm64.apk` adjunto.
- Una etiqueta `vX.Y.Z` publica una versión estable. Numeración y historial en [CHANGELOG.md](CHANGELOG.md).

La app **avisa sola de las versiones nuevas**: al abrirla consulta Releases (cada vez que la abres, como mucho una vez cada 10 minutos) y, si
hay una compilación más reciente, ofrece descargarla e instalarla desde la propia app. La primera vez Android
pide permitir "instalar apps desconocidas" desde Dual-Station. En Ajustes → Actualizaciones se puede desactivar
el aviso, excluir las betas o buscar a mano.

Todas se firman con la misma clave, así que cada APK se instala encima del anterior sin perder estados ni
tarjetas de memoria.

> **Clave de firma.** Por defecto se usa una clave de desarrollo **pública**
> (`android/app/dualstation-dev.keystore`, contraseña `dualstation`), pensada para instalar en tus propios
> dispositivos. Para usar una clave privada, crea en el repositorio los secretos `DS_KEYSTORE_BASE64` (el
> keystore en base64), `DS_KEYSTORE_PASSWORD`, `DS_KEY_ALIAS` y `DS_KEY_PASSWORD`, y CI la usará
> automáticamente. Al cambiar de clave hay que desinstalar la versión anterior una vez.

## Compilar

El APK lo compila GitHub Actions (`.github/workflows/build.yml`), que también deja el artefacto
`dual-station-apk` en cada ejecución.

En local hacen falta el SDK de Android, el NDK r27 y CMake 3.22:

```sh
cd android
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Solo arm64-v8a (AYN Thor, Nvidia Shield).

## Uso

1. **Carpeta de juegos**: elige con el selector del sistema (SAF) la carpeta de los juegos. Formatos: `.cue/.bin`,
   `.chd`, `.pbp`, `.iso`, `.m3u`. No hace falta el permiso de "acceso a todos los archivos": cada archivo de
   la carpeta se abre por SAF y se pasa al core con un enlace a su descriptor, así que un `.cue` encuentra sus
   pistas `.bin`.
2. **Carpeta de BIOS**: elige la carpeta donde tienes las BIOS (`scph5500.bin` JP, `scph5501.bin` US,
   `scph5502.bin` EU…). Dual-Station copia todas las que encuentre y, en cada arranque, el núcleo usa la de la
   región del juego, reconociéndola por su firma y no por el nombre. Las BIOS que añadas después se recogen al
   abrir la app. Sin BIOS se usa OpenBIOS (incluida), mucho menos compatible. No incluyas BIOS ni juegos en el
   repositorio.
3. Elige un juego. Las tarjetas de memoria se guardan solas (una por juego) en
   `Android/data/com.dualstation/files/saves/`, y los estados en `.../files/states/`.

### Mando

El mando del Thor y los mandos Bluetooth funcionan sin controles táctiles. El primer mando que se usa es el
jugador 1, el segundo el jugador 2. La asignación es por posición: abajo = ✕, derecha = ○, izquierda = □,
arriba = △.

| Atajo (mantén **Select**) | Acción |
|---|---|
| L1 / R1 | Separación − / + |
| L2 / R2 | Convergencia − / + |
| □ | Intercambiar ojos |
| △ | Cambiar de modo: 2D → Lado a lado (mismo fotograma) → Lado a lado 3D |
| ↑ / ↓ | Guardar / cargar estado |
| Start | Menú de pausa (también con Atrás, o con OK / menú / play-pausa del mando a distancia) |

Si pulsas Select y lo sueltas sin otro botón, el juego recibe un Select normal.

### Ajustes 3D

- **Separación**: desplazamiento máximo de cada ojo, en píxeles nativos de PSX, para algo en el infinito.
  3 por defecto (6 px de disparidad total sobre 320, ~2 % del ancho).
- **Intensidad**: multiplicador `k` de la separación (100 % por defecto).
- **Convergencia**: profundidad (en unidades SZ del GTE) que cae en el plano de la pantalla. Lo que está
  más cerca sale hacia fuera y lo que está más lejos se mete hacia dentro. Súbela si el personaje sale
  demasiado; bájala para meter más la escena.
- **Intercambiar ojos**: igual que el "Cambio I/D" de la tele.
- **Panorámico 16:9**: activa el hack de pantalla ancha del core, y cada mitad pasa de 4:3 con barras a
  16:9 completo.

## Configurar la tele (Samsung UE48H6200, serie H)

1. Conecta el Thor (USB-C → HDMI) o la Shield a una entrada HDMI y **arranca un juego antes de nada**. La tele
   solo ofrece "Lado a lado" y "Arriba y abajo" si recibe **señal HDMI a 720p o 1080p**. Sin señal, o en la
   antena, solo aparece "2D→3D". Dual-Station pide 1920×1080 a la pantalla externa.
2. `MENU → Imagen → 3D → Modo 3D → Lado a lado`. El modo **no se activa solo**: la tele solo detecta
   automáticamente el 3D *frame packing* de HDMI 1.4, que Dual-Station no usa.
3. Enciende las gafas SSG-5100GB (Bluetooth; la primera vez hay que emparejarlas acercándolas a la tele).
4. Abre el **Patrón 3D** (menú principal, o Start → "Patrón de calibración 3D" en pleno juego):
   - Tapándote el ojo derecho debes leer **IZQ**, y tapándote el izquierdo, **DER**. Si sale al revés,
     intercambia los ojos en Dual-Station (Select + □) o con el "Cambio I/D" de la tele, **pero no con los dos
     a la vez**.
   - El cuadrado **DELANTE** debe salir de la pantalla, **PANTALLA** quedarse en ella, y **DETRÁS** y **FONDO**
     meterse hacia dentro.
   - Es normal ver una **sombra tenue** junto a los cuadrados que no están en el plano de la pantalla: es la
     imagen del otro ojo que se cuela (diafonía), propia de las teles 3D activas LCD. Con el ojo izquierdo, la
     sombra de DELANTE queda a su izquierda y las de DETRÁS/FONDO a su derecha; si es al revés, los ojos están
     intercambiados. PANTALLA nunca tiene sombra.
   - El **círculo debe verse redondo** y el marco 4:3 debe tocar arriba y abajo, con la misma barra negra a cada
     lado. Si se ve ovalado, la tele no está en "Lado a lado" o el formato de imagen de la tele no es el correcto
     (prueba `Imagen → Tamaño de imagen → 16:9` o "Ajuste a pantalla").
5. **Nombre de la entrada HDMI**: si la entrada está configurada o detectada como **"PC"** (`Fuente →
   Herramientas → Editar nombre`), la tele limita el 3D y algunas opciones de imagen. Cámbiala a "Consola de
   juegos", "Reproductor BD" o similar. No es un problema del emulador.
6. Opcional: el **modo Juego** de la tele reduce el retardo, pero en algunos firmwares de la serie H desactiva
   opciones de 3D. Si "Lado a lado" desaparece con el modo Juego activo, desactívalo.

## Primera prueba (orden recomendado)

1. Instala el APK en el Thor y abre el **Patrón 3D** sin HDMI: debe verse en la pantalla de la consola.
2. Conecta el HDMI: el patrón debe pasar a la tele y la consola debe mostrar el panel negro de estado.
   Pon la tele en "Lado a lado" y repasa el punto 4 de la guía de arriba.
3. Arranca un juego en modo **2D** (Select + △ cambia de modo): comprueba la imagen, el sonido y el mando.
4. Pasa a **Lado a lado (mismo fotograma)**: la imagen debe verse plana y bien proporcionada con las gafas.
5. Pasa a **Lado a lado 3D** con Crash Bandicoot, Spyro, Ape Escape o Metal Gear Solid, y ajusta la separación y
   la convergencia. Después prueba Final Fantasy VII o Resident Evil: los personajes 3D deben tener volumen y el
   decorado prerenderizado debe quedarse en el plano de la pantalla.

Si algo falla, un `adb logcat -s DualStation SwanStation` ayuda mucho.

### Otros dispositivos

- **Nvidia Shield (Android TV)**: funciona con la misma APK. La salida HDMI es la pantalla principal, así que
  el juego se dibuja en ella directamente.
  - Aparece en el lanzador de Android TV con su propio banner. La biblioteca se maneja con la cruceta del
    mando (el elemento enfocado se resalta en azul) y los textos y márgenes son más grandes para verse de lejos.
  - En Android TV casi nunca existe el selector de archivos del sistema, así que "Carpeta de juegos" e
    "Importar BIOS" usan un navegador propio por la memoria interna y las unidades USB. La primera vez te
    llevará a los ajustes para activar **"Acceso a todos los archivos"** para Dual-Station; vuelve atrás y
    continúa.
  - Al arrancar un juego se pide a la Shield **1080p** (60 Hz, o 50 Hz en PAL), aunque esté configurada en 4K,
    porque la tele solo ofrece "Lado a lado" con señal de 720p o 1080p. Al salir del juego vuelve a su modo
    normal. Si la Shield no cambia de modo, fíjala a 1080p en Ajustes → Pantalla y sonido → Resolución.
  - **Mando a distancia y mando de juego**: el mando a distancia sirve para la biblioteca, los ajustes y el menú
    de pausa (Atrás, OK, menú o play/pausa lo abren en pleno juego), pero **nunca llega al juego**. Para jugar,
    conecta un mando por Bluetooth o USB, que se convierte en el jugador 1 (y el siguiente en el 2). Los atajos
    3D usan su botón Select (View/Share/Create según el mando).
- **Mini PC con Windows**: este frontend es solo para Android.

## Limitaciones conocidas

- El estéreo solo existe en el renderizador **OpenGL ES** (el que usa Android). Los backends Vulkan, D3D y
  software del core no lo implementan.
- Juegos que leen la VRAM con la CPU (algunos efectos de desenfoque o transiciones) ven la imagen del ojo
  izquierdo.
- El modo "renderizador software para lecturas" y el *downsampling* se desactivan con el 3D.
- La geometría 3D que no pasa por el GTE (raro) sale plana. Las primitivas 2D siempre van en el plano de la
  pantalla.
- Fuera de alcance por ahora: frame packing HDMI 1.4, anaglifo, doble pantalla, juego online y logros.
