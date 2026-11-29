# Arquitectura del estéreo

## Del GTE a la profundidad por vértice

La PSX proyecta los vértices en el GTE y la GPU solo recibe triángulos 2D. SwanStation ya intercepta el GTE
con **PGXP**: cada `RTPS`/`RTPT` guarda la X/Y precisas y la Z (SZ) del vértice, y la asocia a la palabra
SX/SY que la CPU escribe en memoria. Cuando la GPU recibe un polígono, `PGXP::GetPreciseVertex` recupera el
vértice preciso y devuelve `w = SZ / 32768`.

Es la misma idea que `port_stereo_note(SX, SY, sz)` de la implementación de referencia para 3DS
(`Tombi-Decomp/port2/runtime/gte.c`), pero sin tocar el código del juego: la interceptación la hace PGXP en el
recompilador o intérprete.

**Parche (`core/src/core/gpu_hw.h/.cpp`)**: `BatchVertex` tiene un campo nuevo, `sd` (*stereo depth*).
En `GPU_HW::LoadVertices`, un polígono cuyos vértices tienen **todos** una profundidad PGXP válida guarda
`sd = w`. Los demás (rectángulos, líneas, polígonos sin pasar por el GTE, sprites del HUD) tienen `sd = 0`,
es decir, disparidad 0: se quedan en el plano de pantalla y son idénticos en ambos ojos.

## Desplazamiento por ojo (shader de vértices)

`core/src/core/gpu_hw_shadergen.cpp` añade al shader de lotes, solo en GLSL:

```glsl
in float a_stereo_depth;   // atributo 5 = BatchVertex::sd
uniform vec4 u_stereo;     // x: eye*sep*k (px nativos), y: conv (en W), z/w: límites
if (a_stereo_depth > 0.0 && u_stereo.x != 0.0) {
  float factor = clamp(1.0 - u_stereo.y / a_stereo_depth, u_stereo.z, u_stereo.w);
  pos_x += u_stereo.x * factor / 512.0;   // 1 px nativo = 1/512 en NDC
}
```

Es la fórmula del encargo, `x_ojo = x ± sep·k·(1 − conv/w)`:
- `w > conv`: factor positivo. El ojo derecho se desplaza a la derecha y el izquierdo a la izquierda
  (disparidad no cruzada), así que el objeto se ve detrás de la pantalla.
- `w < conv`: factor negativo, y el objeto sale de la pantalla. Se limita a −0,5, como `disp < -S*0.5` en la
  versión para 3DS: lo que sale hacia fuera nunca supera la mitad de la separación máxima.
- Solo se desplaza lo que se dibuja en un **área de dibujo del tamaño de la pantalla** (≥ 255×199, el mismo
  criterio que `c3d_tris` en la versión para 3DS). Las áreas pequeñas son pasadas fuera de pantalla (reflejos,
  texturas generadas). Su resultado lo muestrea después geometría que ya va desplazada, así que desplazarlas
  también duplicaría la disparidad o rompería la textura.
- El desplazamiento es simétrico (−s y +s), así que nada se sale por un borde más que por el otro. Lo más que
  se pierde por los bordes es `sep` píxeles nativos, lo que en la práctica equivale al `EYE_DX` de la versión
  para 3DS.

## Dos VRAM: una por ojo (`gpu_hw_opengl.cpp`)

La PSX dibuja en VRAM y luego muestra una región de ella. Muchos juegos copian o reutilizan zonas de VRAM
(dobles búferes, efectos), así que no basta con dibujar dos veces el último fotograma: **cada ojo tiene su
propia VRAM** (color + profundidad + copia de lectura + textura de display).

- `SwapEye()` intercambia los objetos GL del ojo izquierdo con los de `m_eye_r` y vuelve a enlazar el FBO.
  Así todo el código existente dibuja en el ojo que toque sin cambios.
- `RunBothEyes(f)` ejecuta una operación en el ojo izquierdo y otra vez en el derecho. Se aplica a: lotes de
  polígonos, `FillVRAM`, `UpdateVRAM` (subidas de la CPU, FMV), `CopyVRAM`, la copia de lectura, la
  profundidad desde el bit de máscara y los borrados. Antes de la segunda pasada se restaura el estado de la
  CPU que esas funciones modifican (rectángulo sucio, contador de profundidad), para que ambas pasadas partan
  del mismo estado.
- `ReadVRAM` (lecturas de la CPU) y los estados guardados usan solo el ojo izquierdo.
- `UpdateDisplay` prepara la textura de display de cada ojo, y `Render()` escribe en el framebuffer de
  libretro un fotograma `[ojo izq | ojo der]` del doble de ancho. Si "Intercambiar ojos" está activo, se
  cambian las dos mitades.

### Fotogramas sin profundidad

Si un fotograma termina sin ningún vértice con profundidad (menús, pantallas 2D, FMV), el ojo derecho se
marca como *obsoleto*. A partir de ahí solo se mantiene la VRAM izquierda, y se muestra en ambos ojos sin
gastar la segunda pasada. Con el primer polígono con profundidad se copia la VRAM izquierda a la derecha con
un *blit*. Esa copia es exacta porque todo lo dibujado mientras tanto tenía disparidad 0. Después se vuelve
a renderizar por duplicado. Los estados guardados y los reinicios también marcan el ojo derecho como obsoleto.

Esto es el equivalente de `port_stereo_flat` en la versión para 3DS.

## Composición final (frontend Android)

`android/app/src/main/cpp/compositor.cpp` + `layout.h`:
- La superficie de salida es siempre de 1920×1080 (`SurfaceHolder.setFixedSize`).
- El rectángulo de la imagen se calcula **sobre 1920×1080 completo**: en 4:3 sale 1440×1080 en x=240. Después
  se comprime a la mitad para cada ojo: 720×1080, en x=120 (ojo izquierdo) y en x=1080 (ojo derecho). Cuando
  la tele estira cada mitad ×2, cada ojo vuelve a ocupar 1440×1080 en x=240, sin deformarse. Lo comprueba
  `tests/layout_test.cpp`.
- El core saca píxeles cuadrados (`Display_AspectRatio = PAR 1:1`) y la forma 4:3 o 16:9 la pone solo el
  compositor, para no corregir la relación de aspecto dos veces.

## Valores por defecto y unidades

| Ajuste | Unidad | Por defecto |
|---|---|---|
| Separación | píxeles nativos PSX por ojo (en el infinito) | 3 |
| Intensidad (`k`) | % | 100 |
| Convergencia | SZ del GTE (0–65535) | 1000 |

En la mayoría de los juegos los objetos jugables están entre SZ ≈ 1000 y 8000. Habrá que ajustar la
convergencia por juego, y en el futuro se podría guardar por juego.

## Comparación con la versión de referencia para 3DS (`Tombi-Decomp/port2`)

| Decisión | 3DS (Tombi) | Dual-Station | Motivo |
|---|---|---|---|
| Profundidad del vértice | Tabla hash (SX,SY) → SZ, rellenada desde `gte.c` | W de PGXP (la misma idea, ya integrada en el core) | — |
| Fórmula | `S·k·(1 − zf/z)` solo en el ojo derecho, límite −S/2 | `±sep·k·(1 − conv/w)` simétrica, límite −0,5 | Simétrica: ningún borde pierde más que el otro, y no hace falta `EYE_DX` |
| Recorte de bordes | Toda la imagen derecha se desplaza `EYE_DX` = 64 px | Desplazamiento simétrico (como mucho `sep` px por borde) | — |
| Fotogramas planos | Menos de 64 vértices del GTE por tabla, así que no hay segunda pasada | Ningún polígono con profundidad, así que el ojo derecho queda obsoleto | Igual de eficaz; un umbral sería fácil de añadir |
| Sprites y rectángulos | Disparidad según su posición en la tabla de ordenación (lo lejano primero), y una serie de sprites seguidos mantiene la del primero | Disparidad 0 (plano de pantalla) | Un emulador no sabe a qué tabla de ordenación pertenece cada paquete sin heurísticas por juego. Pendiente: se podría aproximar con la disparidad del último polígono 3D dibujado |
| Áreas de dibujo pequeñas | Sin estéreo | Sin estéreo | Igual |
| Valores por defecto | S = 16 px (ojo derecho), zf = 550 | 3 px por ojo (6 en total), conv = 1000 | La pantalla de 48" pide menos disparidad que la superior de la 3DS. zf = 550 es propio de Tombi |
