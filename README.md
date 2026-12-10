# Cornucopia 1.24

App Android basada en COD (T1, T1.2, T2, escáner, catálogo y papelera) con **impresión directa**
en la NIIMBOT D110_M (etiquetas T14×50), sin pasar por la app oficial. Se instala junto a COD
(`mx.jorge.cornucopia` ≠ `mx.jorge.codt1`). Estilo «Nácar» e icono de nautilus.

## Cambios de la 1.24

- **Inicio con cuatro botones de metal cepillado, sin nombre** (2 × 2): T1 (círculo naranja), T2 (flor dorada sobre azul), T3 (gotas roja y verde) y Catálogo (cuatro cuadros). T1 es una **carpeta**: al tocarlo aparecen T1, T1.2 y T1.3.
- El texto de **HISTORIAL** va centrado.

## Cambios de la 1.23

- **COMBINAR ya no duplica**: si un producto del respaldo tiene el mismo nombre que uno tuyo en la misma sección (T1, T1.2, T1.3, T2 o T3) pero otros valores, no se agrega como copia. Al terminar sale una sola ventana **¿SUSTITUIR?** con la lista: **SÍ** (tus productos toman los valores del respaldo), **NO** (se quedan como los tienes) o **REVISAR** (uno por uno, con tus valores y los del respaldo). Los productos nuevos se agregan como antes.

## Cambios de la 1.22

- **Banda inferior** en todas las pantallas (también en Calibración), solo con íconos: INICIO (casa), RESPALDO (nube), ESCÁNER (al centro, en una lente), CALIBRACIÓN (engrane) y PAPELERA. Se quitaron los botones INICIO y VOLVER de las pantallas (atrás del teléfono); se conserva CANCELAR al generar un producto de T1…T3.
- **Inicio**: HISTORIAL ocupa el lugar de REPETIR ÚLTIMA IMPRESIÓN (ahí se repite cualquier impresión); se quitaron RESTAURAR ORIGINAL y los botones que pasaron a la banda.
- **Código escaneado**: si un CODE 128 tiene la estructura y fórmula de T1, T1.2, T1.3 o T3, la línea verde lo dice, no aparecen campos y el botón AGREGAR A T… crea el producto repartiendo sus cifras (T3: el importe queda como precio y el peso en 1; T1.2: el sufijo se escribe después) y abre su pantalla para ponerle nombre. Orden: AGREGAR…, DETALLES, IMPRIMIR, GUARDAR EN GALERÍA, VER EN GALERÍA.
- **Producto del Catálogo**: ACTUALIZAR, DETALLES, IMPRIMIR, GUARDAR EN GALERÍA, VER EN GALERÍA, FOTO DEL PRODUCTO y DESHACER (anteriores = último ACTUALIZAR; originales = último respaldo). Al salir conserva lo escrito.
- **Lista del Catálogo**: vista previa de la foto a la izquierda de cada producto.

## Cambios de la 1.21

- **Lupa** en la esquina superior derecha de la pantalla principal: búsqueda general en T1, T1.2, T1.3, T2, T3 y el Catálogo mientras escribes (letras o números). Busca en el nombre y en los números de los campos editables y de los calculados (verificador, importe y código completo), sin importar acentos. Muestra "PRODUCTO / UBICACIÓN" (ej. PYMAM / T1.2); al tocarlo se abre, y el botón atrás del teléfono regresa a la búsqueda.
- **Precio** en los productos del Catálogo: campo "~$" junto al peso (también al agregar al catálogo). Se guarda con ACTUALIZAR, IMPRIMIR o GUARDAR EN GALERÍA, va en los respaldos y se muestra en los resultados de búsqueda del Catálogo.

## Cambios de la 1.20

- **DESHACER** en los productos de T1, T1.2, T1.3, T2 y T3 (reemplaza a "Restablecer"). Ofrece:
  - **VALORES ANTERIORES**: los de la última vez que se pulsó GUARDAR Y GENERAR.
  - **VALORES ORIGINALES**: los de fábrica si el producto viene con la app; si no, los del último respaldo; si no hay respaldo, los mismos que los anteriores.
- Al salir de la pantalla de un producto (VOLVER, atrás, inicio o cerrar la app) se guarda lo que tengan sus campos. Si el nombre queda vacío, se conserva el anterior.
- **Respaldo automático solo a las 4:00 PM y a las 12:00 AM** (`cornucopia-auto-AAAAMMDD-1600.json` / `-0000.json` en Descargas/Cornucopia), aunque la app esté cerrada y solo si el catálogo cambió. Si el teléfono estaba apagado a esa hora, se hace al encender o al abrir la app. Antes de importar se guarda una copia de seguridad (`cornucopia-seguridad-…`).

## Cambios de la 1.19

- **Producto del Catálogo**: el encabezado ya no dice «CATÁLOGO», es el nombre del producto. Debajo va la **foto del producto** (≈3.3 × 4 cm) y abajo el código. Si no tiene foto se ve un recuadro de «falta foto».
- Botón **FOTO DEL PRODUCTO** debajo de IMPRIMIR (o toca el recuadro): TOMAR FOTO, ELEGIR IMAGEN o QUITAR FOTO. La foto se guarda reducida dentro de la app (no queda copia en la galería).
- **Respaldo**: cada producto lleva su **ubicación** (`"ubicacion": "T1"`, `"T1.2"`, `"T1.3"`, `"T2"`, `"T3"`, `"CATÁLOGO"`, `"PAPELERA"`) y al importar va a esa sección aunque venga en otra lista. Las fotos del Catálogo viajan en el respaldo (`"fotos"`).
- **COMBINAR ya no se salta productos de los botones T**: antes, un producto con el mismo id que uno que ya tenías (p. ej. un PYMAM de fábrica que editaste) se ignoraba. Ahora se compara por nombre y campos: si es igual no se duplica; si es distinto entra con un id nuevo.
- **Código escaneado**: la línea verde de arriba dice si coincide con algún producto de la app y dónde está (p. ej. `COINCIDE CON: T1 · PYMAM`), o si no coincide.

## Cambios de la 1.18

- **T1.3**: mismos campos que T1 (código 7, precio 6, peso 5) pero como las etiquetas NO PLU: verificador GS1 módulo 10 (de izquierda a derecha ×1, ×3, ×1…; ej. 250353800300000750 → 7) y armado START C → 9 pares → CODE B → último dígito, en el PNG y en la impresión directa. Muestra el dígito verificador y el código completo mientras escribes. Empieza vacía; entra en respaldo, papelera, búsqueda e historial.
- DETALLES reconoce T1.3.
- **1.18.1**: T1 ahora se arma igual que las etiquetas «PLU:»: START B → primer dígito → CODE C → 9 pares (antes START A), en el PNG y en la impresión directa. El número y el verificador de T1 no cambian. T1.2 (impresión directa) y el Catálogo siguen como estaban.

## Cambios de la 1.17

- Se quitó el botón **COMPARTIR IMAGEN**.
- **IMPRIMIR EN NIIMBOT** ya no está en las pantallas de producto: ahora es un botón largo en la ventana IMPRIMIR, debajo de D1, D2 y D1 & 2.
- **DETALLES** (debajo de AGREGAR AL CATÁLOGO en un código escaneado): tipo y contenido; si cuadra con la fórmula de T1, T1.2, T2 o T3 (con sus campos: código, precio, peso, importe, verificador); si ya está en la app; y el **armado** CODE 128. La cámara de Google no entrega las barras, así que el armado se mide con **VER ARMADO CON FOTO** (o directo si el código vino de una imagen de la galería).
- **1.17.1**: en un producto del Catálogo, el nombre ya se puede editar y el botón **ACTUALIZAR** guarda nombre y peso solo en Cornucopia, sin crear imagen en la galería.

## Cambios de la 1.16

- **Estilo neumórfico índigo** en toda la app: fondo de goma oscura, teclas elevadas con luz arriba y sombra abajo (se hunden al tocarlas), campos hundidos, ventanas emergentes índigo, inicio con íconos en pozos hundidos, Calibración y widget en el mismo estilo.
- **Ícono nuevo**: la misma concha en tonos índigo, en relieve sobre fondo índigo oscuro.
- **T2**: campos de solo lectura IMPORTE (5 cifras) y código completo, calculados mientras escribes, como en T3.

## Cambios de la 1.15

- **T3 rehecho con 5 campos**: 1 CÓDIGO (8 dígitos), 2 PRECIO y 3 PESO (editables, con decimales); 4 IMPORTE = precio × peso redondeado a centésimas (milésima 5 o más sube la centésima) en 6 posiciones millares…centésimas con ceros a la izquierda (23.4457 → 002345); 5 código completo = código + importe + verificador GS1. Los campos 4 y 5 son de solo lectura. Si el importe pasa de 9999.99 avisa.
- **1.15.1**: la impresión directa de T3 usa el mismo patrón de barras que la etiqueta original (Start C, 7 pares, Code B, último dígito), igual que el PNG.

## Cambios de la 1.14

- **T3**: nueva sección con los mismos botones que T1 (buscar, ordenar, papelera, agregar). Cada producto tiene dos campos: 8 y 6 cifras, y abajo el **dígito verificador** (solo lectura). El código es de 15 dígitos: 14 + verificador GS1 módulo 10 (desde la derecha ×3, ×1…).
- El PNG de T3 usa el mismo patrón CODE 128 que las etiquetas originales (Start C, 7 pares, Code B, último dígito, como T1.2); la impresión directa en NIIMBOT usa el CODE 128 normal (mismos dígitos y largo, más resistente).
- T3 entra en el respaldo; un respaldo viejo sin T3 ya no borra los T3 al reemplazar. RESTAURAR ORIGINAL no toca T3.

## Cambios de la 1.13

- **Buscar por nombre o por peso** en el Catálogo (un número busca ± 20 de peso y también en el nombre; texto busca palabras sin importar acentos). T1, T1.2 y T2 tienen un campo BUSCAR que filtra la lista.
- **REPETIR ÚLTIMA IMPRESIÓN** en la pantalla principal (mismo producto y densidades).
- **Vista previa real** en la ventana IMPRIMIR: la etiqueta tal como saldrá (largo y centrado con la impresora, rollo y receta actuales) y la receta usada.
- **Pantalla principal compacta**: una línea `D11_H · 🔋 75% · 🏷 96/150 · 50 MM` (tócala para el detalle) y botones en dos columnas.
- **Aviso naranja de rollo** con menos de 15 etiquetas (también en la ventana IMPRIMIR y en el widget).
- **Conexión rápida**: la impresora se queda conectada 3 minutos después de imprimir; la siguiente sale sin esperar. Botón **SOLTAR** para liberarla antes (y se suelta sola al ir a la app NIIMBOT).
- **Historial** de impresiones: qué, cuándo, impresora, etiqueta, receta (L/R/C), densidad, y si falló; tocar una la vuelve a imprimir.
- **Widget** para la pantalla de inicio: batería, rollo, imagen de la última etiqueta impresa con sus parámetros, y botón **REPETIR ÚLTIMA** (abre la ventana IMPRIMIR con vista previa; no imprime a ciegas).
- **QA** (ver `docs/QA-1.13.md`): un producto dañado ya no borra las listas; girar el teléfono ya no corta la impresión; una etiqueta que sí salió ya no se cuenta como fallida; los códigos demasiado largos avisan en vez de imprimir ilegible; mensajes de error en español; el nombre del PNG viene con el del producto.

## Cambios de la 1.12

- **ESCANEAR CÓDIGO** ofrece tres opciones: con la cámara, **desde una imagen de la galería** (p. ej. un código bajado de internet, se agrega como producto) y **verificar calidad de una etiqueta**.
- **Verificador** (foto o imagen): contenido, patrón CODE 128 (inicio A/B/C, cambios de modo, si es igual al de IMPRIMIR o formato T1.2), grosor de barras y espacios, espacio/barra fina más débil, margen blanco y, sobre fondo oscuro, tamaño estimado contra tu receta. Veredicto: se lee bien / puede costar / probablemente no lea.

## Cambios de la 1.11

- **Respaldo del catálogo** (botón en la pantalla principal): T1, T1.2, T2, Catálogo y Papelera en un archivo JSON con número de formato.
  - **Automático**: una copia al día en Descargas/Cornucopia cuando el catálogo cambia (sobrevive a desinstalar la app).
  - **Guardar respaldo en…**: elige dónde (Drive, Descargas, etc.).
  - **Importar respaldo**: COMBINAR (agrega lo que falte, sin duplicar códigos) o REEMPLAZAR. Antes de importar guarda una copia de lo actual.
  - Compatibilidad: `formato` + migraciones; los campos que falten se completan y los desconocidos se ignoran.

## Cambios de la 1.10

- **La app aprende tus rollos**: si el chip no se reconoce, la tarjeta de la pantalla principal pregunta "¿De qué tamaño es este rollo?" (40 / 50 mm) y recuerda ese código de chip. Con **¿TAMAÑO EQUIVOCADO?** se corrige uno ya reconocido. Lo aprendido tiene prioridad sobre la detección automática.
- Un rollo no reconocido usa 50 mm (no hereda el largo del rollo anterior).

## Cambios de la 1.9

- **Largo de etiqueta automático**: al conectar se lee el chip del rollo (125 etiquetas = 14×50, 160 = 12×40, o el tamaño escrito en su código) y cada etiqueta se dibuja a ese largo. En Calibración se puede fijar a mano (AUTO / 40 / 50 mm).
- **Recetas por impresora × etiqueta × código** para el botón IMPRIMIR (largo, engrosado, corrimiento y densidad sugerida). De fábrica: 50 mm → CODE 128 L47, EAN L38; 40 mm → CODE 128 L38, EAN L36.
- **Calibración**: selectores de etiqueta y de código (CODE 128 / EAN-13), línea "IMPRIMIR USA…", y botones **APLICAR A IMPRIMIR** y **RESTABLECER**.
- La tarjeta de la pantalla principal muestra la etiqueta detectada y lo que trae el chip del rollo.

## Cambios de la 1.8

- **Estado de la impresora en la pantalla principal**: modelo, batería y etiquetas restantes del rollo (chip RFID de los rollos originales), con barra de progreso. Se actualiza al imprimir o con **ACTUALIZAR IMPRESORA**.
- **Densidad sugerida con la D11_H**: D1 para todos los códigos (CODE 128 y EAN/UPC). Con la D110_M sigue D1 para CODE 128 y D2 para EAN/UPC.

## Cambios de la 1.7

- **NIIMBOT D11_H** (300 dpi, cabezal de 144 puntos, model id 528) además de la D110_M (203 dpi).
- La impresora se **detecta sola al conectar** y cada etiqueta se dibuja a su resolución: D110_M 400×96 puntos, D11_H 591×144 puntos por etiqueta T14×50.
- **Corrimiento por impresora**: D110_M conserva su valor (+0.8 mm de inicio); D11_H empieza en 0 porque calibra la etiqueta sola.
- El registro de impresión incluye el modelo en el nombre del archivo.
- Ajuste 0.2 también acepta la D11_H.

## Cambios de la 1.6

- **CODE 128 sin engrosado** en D1 y D2: el R-0.05 de D1 dejaba algunos espacios de 1 módulo con una sola columna blanca.
- **Espacios protegidos** (CODE 128): cada espacio conserva al menos 2 columnas completamente blancas, sin puntos sueltos del aserrado. Cada barra conserva al menos 2 columnas negras sólidas.
- **Stop nítido** igual que en la 1.4.
- **EAN/UPC igual que en la 1.3 y la 1.4** (se quita la guarda nítida de la 1.5).
- **Registro de impresión**: cada etiqueta guarda en `Pictures/Cornucopia/Registro` la imagen exacta enviada (ampliada ×4), con código, densidad, reducción, corrimiento y versión en el nombre.

## Cambios de la 1.5

- **Guarda final nítida en EAN/UPC**: en la impresión directa de EAN-13, EAN-8, UPC-A y UPC-E, la guarda final (101) se dibuja igual que el Stop del CODE 128: orillas en puntos enteros, sin aserrado ni engrosado.

## Cambios de la 1.4

- **Stop nítido**: en la impresión directa de CODE 128, el símbolo final (Stop) se dibuja con orillas en puntos enteros, sin aserrado ni engrosado, y con sus espacios de 1 módulo siempre blancos.

## Cambios de la 1.3

- **IMPRIMIR con T1.2** usa el CODE 128 normal (el mismo de Calibración). El lector entrega los mismos dígitos y la letra se sigue imprimiendo abajo, pero el patrón tiene menos barras finas y lee mejor. El PNG y «Imprimir en NIIMBOT» siguen con el patrón T1.2 original.
- **Receta validada** para CODE 128 en impresión directa: D1 con barras engrosadas 0.05 mm (R-0.05) y D2 sin cambio (R0).

## Cambios de la 1.2

- **Corrimiento**: el botón IMPRIMIR mueve el código 0.8 mm a la derecha para centrarlo (la D110_M lo dejaba cargado a la izquierda y el margen de 1.5 mm no alcanzaba sobre fondos oscuros). Se ajusta en CALIBRACIÓN DE IMPRESORA → «Corrimiento que usa el botón IMPRIMIR».
- **Calibración**: campo nuevo «Corrimiento (mm)» con varios valores separados por coma; la etiqueta lo muestra como `C+0.8`.
- **Densidad sugerida**: en la ventana IMPRIMIR, D1 para CODE 128 y D2 para EAN/UPC (con D1 sus barras pueden salir demasiado delgadas).

## Cambios de la 1.1

1. En las pantallas que tenían **IMPRIMIR EN NIIMBOT** hay un botón nuevo **IMPRIMIR** (directo) y, debajo, el de NIIMBOT.
2. El catálogo tiene un campo **BUSCAR POR PESO**: muestra los productos dentro de ± 20, el más cercano primero.
3. Los resultados salen en una lista debajo del campo; al tocar uno se abre el producto.
4. El catálogo se ordena automáticamente por peso, de menor a mayor (los productos sin peso van al final).
5. La impresión directa solo usa las densidades probadas: **1 y 2**.
6. Al tocar **IMPRIMIR** aparece una ventana con **D1**, **D2** y **D1 & 2** (dos etiquetas).
7. Para imprimir directo no hace falta guardar en galería ni poner nombre.
8. Desde el catálogo, la imagen se guarda como `NOMBRE-PESO.png` en `Pictures/Cornucopia`.
9. Pantalla de un producto del catálogo: **GUARDAR EN GALERÍA**, **IMPRIMIR**, **IMPRIMIR EN NIIMBOT**, **INICIO**.
10. La automatización de NIIMBOT solo escucha a la app NIIMBOT y, antes de tocar, comprueba que NIIMBOT esté al frente. Si no lo está, cancela sin tocar nada (antes tocaba a ciegas un punto fijo de la pantalla y podía caer en otra app).
11. Se quitó **T3 · PRÓXIMAMENTE**.
12. Toda la interfaz sigue en mayúsculas.

La pantalla de calibración de la 0.1.2 sigue disponible desde **CALIBRACIÓN DE IMPRESORA**, con su historial.

## Impresión directa

Usa el mismo camino que pasó la prueba con el lector difícil (#4 D1 L47 R0 ASE):
dibujo a 8 puntos/mm (203 dpi), bordes aserrados (Floyd–Steinberg), sin reducción y número de 1 mm.

| Código | Largo × alto de barras |
|---|---|
| CODE 128 (T1, T1.2, escaneados) | 47 × 6 mm |
| EAN-13 (T2, escaneados) | 38 × 8 mm |
| EAN-8, UPC-A, UPC-E | módulo de 0.4 mm × 8 mm |

Antes de imprimir directo, la D110_M debe estar **desconectada de la app NIIMBOT**.

## Ajuste (app aparte)

La carpeta `ajuste/` es una app mínima, **Ajuste**, que se instala junto a Cornucopia (`mx.jorge.cornucopia.ajuste`) para re-acomodar el rollo después de cortar:

- **Pruebas 0.4** para repetir el ajuste que hace la D11_H al cerrar la tapa o al prenderla (saca el papel hasta el hueco y lo regresa), sin gastar etiquetas: **A · TRABAJO VACÍO** (PrintStart → PrintEnd sin páginas) y **B · CAMBIAR TIPO DE PAPEL** (5 → 1).
- **CALIBRAR AVANCE DEL ROLLO** (0.3, para la D11_H; en la prueba no hizo nada): manda CalibrateHeight (0x59), el mismo comando que «Calibración de avance de papel» de la app NIIMBOT, con el tipo de papel (1 = etiquetas con hueco). Puede avanzar una o varias etiquetas hasta encontrar el hueco. Registra la respuesta cruda para saber si la impresora lo aceptó.
- **AJUSTAR POSICIÓN (0x8E)**: LabelPositioningCalibration. Es experimental: en otros modelos avanza unos 15 cm de papel.
- **ETIQUETA EN BLANCO**: imprime una etiqueta vacía para que la impresora avance hasta el siguiente hueco. Es seguro, pero gasta una etiqueta.

Se compila con su propio flujo; el APK queda en **Actions → Build Ajuste APK → Artifacts → Ajuste-debug-apk**.

## Compilar

GitHub Actions compila en cada cambio a `main`; el APK queda en **Actions → último build → Artifacts → Cornucopia-debug-apk**.

`keystore/debug.keystore` es una llave de depuración fija (contraseña `android`) para que cada APK
nuevo se instale encima del anterior sin borrar los datos. No sirve para publicar en Play Store.

## Créditos

El módulo `niimbot-driver` viene de OpenNiimbot-NiimBridge (MIT). Ver `THIRD_PARTY_NOTICES.md`.
El escáner usa Google Code Scanner; la generación multiformato usa ZXing Core.
