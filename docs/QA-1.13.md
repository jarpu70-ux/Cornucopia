# Cornucopia 1.13 · Informe de QA

Pruebas automáticas en `app/src/test` (se corren solas en GitHub Actions, flujo **QA tests**, en cada cambio).
Resultado final: **32 de 32 pruebas pasan**.

## Cómo se simuló

- **Impresora simulada** (`FakeNiimbot`): habla el protocolo NIIMBOT real (GetInfo, chip RFID, densidad, PrintStart, filas 0x83/0x84/0x85, PageEnd, estado, PrintEnd), fragmenta las respuestas como Bluetooth y reconstruye cada etiqueta punto por punto. Se le pueden provocar fallas: apagarse, error de tapa, modelo equivocado, rollo sin chip.
- **Papel térmico simulado** (`PrintSim`): cada punto del cabezal es una mancha gaussiana; tres condiciones: NOMINAL, SE CORRE (barras más gruesas, tipo D2 o rollo sensible) y DÉBIL (barras más delgadas). Luego un lector con desenfoque decodifica con ZXing.
- **Recorrido de botones** (`UiCrawlTest`): abre la app y toca cada botón y cada opción de cada ventana hasta 6 niveles (246 caminos, 71 pantallas o ventanas distintas), reiniciando desde un estado limpio en cada camino.
- **Pruebas de lógica y datos**: 5000 T1 al azar contra un cálculo independiente, 3000 CODE 128 al azar ida y vuelta, EAN-13, T1.2, T2 con límites, búsqueda, detección de rollo, respaldo con archivos hostiles, historial dañado.

## Fallos críticos encontrados y corregidos

1. **Pérdida total de datos**: un solo producto dañado en T1 o T2 borraba T1, T1.2 **y** T2 y volvía a los de fábrica; uno dañado en el Catálogo borraba el catálogo entero. Ahora se salta solo ese producto, y si una lista completa está ilegible se guarda una copia (`*_danado`) antes de seguir.
2. **Girar el teléfono cortaba la impresión** (la pantalla se recreaba y cancelaba el trabajo a media etiqueta). Ahora no se recrea al girar ni al cambiar a modo oscuro, y una impresión en curso siempre termina.
3. **Etiqueta impresa contada como fallida**: si la impresora se apagaba justo después de imprimir (antes de contestar PrintEnd), la app decía "0 de 1"; el usuario reimprimía y quedaba duplicada. Ahora cuenta las etiquetas que la impresora ya confirmó.
4. **Códigos largos imprimían ilegibles sin avisar**: un CODE 128 de 27 caracteres daba barras de 0.11–0.14 mm. Ahora hay un mínimo de 1.9 puntos por barra delgada y avisa: "EL CÓDIGO ES DEMASIADO LARGO PARA ESTA ETIQUETA". El umbral salió de la simulación: 1.82 puntos fallaba con tinta corrida; 1.95 pasa todo.
5. **Mensajes en inglés al usuario**: "printer returned error after PageEnd" y "timeout waiting for…". Ahora: revisar tapa, rollo y que esté encendida.
6. **Teléfono sin servicios de Google**: la app podía cerrarse al abrir. Ahora solo se desactiva el escáner con cámara.
7. **Fuga en el driver**: una espera cancelada dejaba un oyente huérfano en el Bluetooth. Corregido.
8. **Pantalla trabada al imprimir**: la imagen ×4 del registro se generaba en el hilo de la pantalla. Ahora va en segundo plano.

## Mejoras menores

- En T1, T1.2 y T2 el nombre del archivo PNG ya viene con el nombre del producto.
- Al ir a IMPRIMIR EN NIIMBOT, Cornucopia suelta la impresora para que la app oficial pueda conectarse.

## Conexión persistente (punto 7)

- 3 impresiones seguidas abren **1** sola conexión.
- La conexión vence a los 3 minutos y se cierra sola.
- Si la impresora se apagó entre impresiones, la prueba de vida (2.5 s) la detecta y reconecta sola, sin duplicar etiquetas.
- Dos pantallas imprimiendo a la vez (Calibración y producto) se ponen en fila: nunca se mezclan.
- Doble toque en IMPRIMIR: el segundo se ignora.

## Impresión simulada: T1, T1.2, T2 y catálogo

El largo y el centrado se midieron sobre los puntos que recibió la impresora. El D110_M tiene C+0.75 frente a +0.8 de su receta: es el redondeo a puntos enteros.

- T2 **MUSLFSCO** no genera código: Tercer campo debe contener de 1 a 4 dígitos sin contar el punto decimal. (dato de fábrica incompleto)
| Impresora | Rollo | Origen | Producto | Módulo | Largo/centro | Nominal | Se corre | Débil | Peor elemento | Espacio mín. |
|---|---|---|---|---|---|---|---|---|---|---|
| D110_M | 50 | T1 | PYMAM | 0.301 mm (2.41 pt) | L47.0 C+0.75 | ✅ | ✅ | ✅ | 0.55 mód | 2.50 pt |
| D110_M | 50 | T1 | CCHBCO | 0.301 mm (2.41 pt) | L47.0 C+0.75 | ✅ | ✅ | ✅ | 0.55 mód | 2.50 pt |
| D110_M | 50 | T1 | PLLENTCRIO | 0.301 mm (2.41 pt) | L47.0 C+0.75 | ✅ | ✅ | ✅ | 0.55 mód | 2.50 pt |
| D110_M | 50 | T1 | PCHAMER | 0.301 mm (2.41 pt) | L47.0 C+0.75 | ✅ | ✅ | ✅ | 0.55 mód | 2.50 pt |
| D110_M | 50 | T1.2 | PYMAM | 0.301 mm (2.41 pt) | L47.0 C+0.75 | ✅ | ✅ | ✅ | 0.55 mód | 2.50 pt |
| D110_M | 50 | T2 | PYMAM | 0.400 mm (3.20 pt) | L38.0 C+0.75 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | T2 | PECHAMER | 0.400 mm (3.20 pt) | L38.0 C+0.75 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | T2 | PLLENTFSCO | 0.400 mm (3.20 pt) | L38.0 C+0.75 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | T2 | MILPECHFSCO | 0.400 mm (3.20 pt) | L38.0 C+0.75 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | T2 | PIERCDO | 0.400 mm (3.20 pt) | L38.0 C+0.75 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | CATÁLOGO | EAN13 SUPER | 0.400 mm (3.20 pt) | L38.0 C+0.75 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | CATÁLOGO | EAN8 | 0.400 mm (3.20 pt) | L26.9 C+0.81 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | CATÁLOGO | UPC-A | 0.400 mm (3.20 pt) | L38.0 C+0.75 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | CATÁLOGO | UPC-E | 0.400 mm (3.20 pt) | L20.4 C+0.81 | ✅ | ✅ | ✅ | 0.41 mód | 3.50 pt |
| D110_M | 50 | CATÁLOGO | ALFANUM | 0.281 mm (2.25 pt) | L47.0 C+0.75 | ✅ | ✅ | ✅ | 0.55 mód | 2.50 pt |
| D110_M | 50 | CATÁLOGO | NUM 24 | 0.281 mm (2.25 pt) | L47.0 C+0.75 | ✅ | ✅ | ✅ | 0.56 mód | 2.50 pt |
| D110_M | 50 | CATÁLOGO | LARGO 27 | — | NO IMPRIME: El código es demasiado largo para esta etiqueta: cada barra delgada mediría 0.14 mm (mínimo 0.24 mm con NIIMBOT D110_M). Usa un código más corto o una etiqueta más larga. | | | | | |
| D110_M | 40 | T1 | PYMAM | 0.244 mm (1.95 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.74 mód | 2.50 pt |
| D110_M | 40 | T1 | CCHBCO | 0.244 mm (1.95 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.72 mód | 2.50 pt |
| D110_M | 40 | T1 | PLLENTCRIO | 0.244 mm (1.95 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.72 mód | 2.50 pt |
| D110_M | 40 | T1 | PCHAMER | 0.244 mm (1.95 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.74 mód | 2.50 pt |
| D110_M | 40 | T1.2 | PYMAM | 0.244 mm (1.95 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.74 mód | 2.50 pt |
| D110_M | 40 | T2 | PYMAM | 0.379 mm (3.03 pt) | L36.0 C+0.00 | ✅ | ✅ | ✅ | 0.47 mód | 3.50 pt |
| D110_M | 40 | T2 | PECHAMER | 0.379 mm (3.03 pt) | L36.0 C+0.00 | ✅ | ✅ | ✅ | 0.47 mód | 3.50 pt |
| D110_M | 40 | T2 | PLLENTFSCO | 0.379 mm (3.03 pt) | L36.0 C+0.00 | ✅ | ✅ | ✅ | 0.47 mód | 3.50 pt |
| D110_M | 40 | T2 | MILPECHFSCO | 0.379 mm (3.03 pt) | L36.0 C+0.00 | ✅ | ✅ | ✅ | 0.47 mód | 3.50 pt |
| D110_M | 40 | T2 | PIERCDO | 0.379 mm (3.03 pt) | L36.0 C+0.00 | ✅ | ✅ | ✅ | 0.47 mód | 3.50 pt |
| D110_M | 40 | CATÁLOGO | EAN13 SUPER | 0.379 mm (3.03 pt) | L36.0 C+0.00 | ✅ | ✅ | ✅ | 0.47 mód | 3.50 pt |
| D110_M | 40 | CATÁLOGO | EAN8 | 0.379 mm (3.03 pt) | L25.5 C+0.00 | ✅ | ✅ | ✅ | 0.46 mód | 3.50 pt |
| D110_M | 40 | CATÁLOGO | UPC-A | 0.379 mm (3.03 pt) | L36.0 C+0.00 | ✅ | ✅ | ✅ | 0.48 mód | 3.50 pt |
| D110_M | 40 | CATÁLOGO | UPC-E | 0.379 mm (3.03 pt) | L19.3 C+0.00 | ✅ | ✅ | ✅ | 0.47 mód | 3.50 pt |
| D110_M | 40 | CATÁLOGO | ALFANUM | — | NO IMPRIME: El código es demasiado largo para esta etiqueta: cada barra delgada mediría 0.23 mm (mínimo 0.24 mm con NIIMBOT D110_M). Usa un código más corto o una etiqueta más larga. | | | | | |
| D110_M | 40 | CATÁLOGO | NUM 24 | — | NO IMPRIME: El código es demasiado largo para esta etiqueta: cada barra delgada mediría 0.23 mm (mínimo 0.24 mm con NIIMBOT D110_M). Usa un código más corto o una etiqueta más larga. | | | | | |
| D110_M | 40 | CATÁLOGO | LARGO 27 | — | NO IMPRIME: El código es demasiado largo para esta etiqueta: cada barra delgada mediría 0.11 mm (mínimo 0.24 mm con NIIMBOT D110_M). Usa un código más corto o una etiqueta más larga. | | | | | |
| D11_H | 50 | T1 | PYMAM | 0.301 mm (3.56 pt) | L47.0 C+0.00 | ✅ | ✅ | ✅ | 0.39 mód | 3.50 pt |
| D11_H | 50 | T1 | CCHBCO | 0.301 mm (3.56 pt) | L47.0 C+0.00 | ✅ | ✅ | ✅ | 0.39 mód | 3.50 pt |
| D11_H | 50 | T1 | PLLENTCRIO | 0.301 mm (3.56 pt) | L47.0 C+0.00 | ✅ | ✅ | ✅ | 0.33 mód | 3.50 pt |
| D11_H | 50 | T1 | PCHAMER | 0.301 mm (3.56 pt) | L47.0 C+0.00 | ✅ | ✅ | ✅ | 0.39 mód | 3.50 pt |
| D11_H | 50 | T1.2 | PYMAM | 0.301 mm (3.56 pt) | L47.0 C+0.00 | ✅ | ✅ | ✅ | 0.39 mód | 3.50 pt |
| D11_H | 50 | T2 | PYMAM | 0.400 mm (4.72 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.28 mód | 4.50 pt |
| D11_H | 50 | T2 | PECHAMER | 0.400 mm (4.72 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.28 mód | 4.50 pt |
| D11_H | 50 | T2 | PLLENTFSCO | 0.400 mm (4.72 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.28 mód | 4.50 pt |
| D11_H | 50 | T2 | MILPECHFSCO | 0.400 mm (4.72 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.28 mód | 4.50 pt |
| D11_H | 50 | T2 | PIERCDO | 0.400 mm (4.72 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.28 mód | 4.50 pt |
| D11_H | 50 | CATÁLOGO | EAN13 SUPER | 0.400 mm (4.72 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.28 mód | 4.50 pt |
| D11_H | 50 | CATÁLOGO | EAN8 | 0.400 mm (4.72 pt) | L26.8 C+0.00 | ✅ | ✅ | ✅ | 0.28 mód | 4.50 pt |
| D11_H | 50 | CATÁLOGO | UPC-A | 0.400 mm (4.72 pt) | L38.0 C+0.00 | ✅ | ✅ | ✅ | 0.30 mód | 4.50 pt |
| D11_H | 50 | CATÁLOGO | UPC-E | 0.400 mm (4.72 pt) | L20.4 C+0.00 | ✅ | ✅ | ✅ | 0.26 mód | 4.50 pt |
| D11_H | 50 | CATÁLOGO | ALFANUM | 0.281 mm (3.32 pt) | L47.0 C+0.00 | ✅ | ✅ | ✅ | 0.36 mód | 3.50 pt |
| D11_H | 50 | CATÁLOGO | NUM 24 | 0.281 mm (3.32 pt) | L47.0 C+0.00 | ✅ | ✅ | ✅ | 0.35 mód | 3.50 pt |
| D11_H | 50 | CATÁLOGO | LARGO 27 | — | NO IMPRIME: El código es demasiado largo para esta etiqueta: cada barra delgada mediría 0.14 mm (mínimo 0.16 mm con NIIMBOT D11_H). Usa un código más corto o una etiqueta más larga. | | | | | |
| D11_H | 40 | T1 | PYMAM | 0.244 mm (2.88 pt) | L37.9 C+0.00 | ✅ | ✅ | ✅ | 0.48 mód | 2.50 pt |
| D11_H | 40 | T1 | CCHBCO | 0.244 mm (2.88 pt) | L37.9 C+0.00 | ✅ | ✅ | ✅ | 0.48 mód | 2.50 pt |
| D11_H | 40 | T1 | PLLENTCRIO | 0.244 mm (2.88 pt) | L37.9 C+0.00 | ✅ | ✅ | ✅ | 0.48 mód | 2.50 pt |
| D11_H | 40 | T1 | PCHAMER | 0.244 mm (2.88 pt) | L37.9 C+0.00 | ✅ | ✅ | ✅ | 0.48 mód | 2.50 pt |
| D11_H | 40 | T1.2 | PYMAM | 0.244 mm (2.88 pt) | L37.9 C+0.00 | ✅ | ✅ | ✅ | 0.48 mód | 2.50 pt |
| D11_H | 40 | T2 | PYMAM | 0.379 mm (4.48 pt) | L36.1 C+0.00 | ✅ | ✅ | ✅ | 0.24 mód | 4.50 pt |
| D11_H | 40 | T2 | PECHAMER | 0.379 mm (4.48 pt) | L36.1 C+0.00 | ✅ | ✅ | ✅ | 0.24 mód | 4.50 pt |
| D11_H | 40 | T2 | PLLENTFSCO | 0.379 mm (4.48 pt) | L36.1 C+0.00 | ✅ | ✅ | ✅ | 0.32 mód | 4.50 pt |
| D11_H | 40 | T2 | MILPECHFSCO | 0.379 mm (4.48 pt) | L36.1 C+0.00 | ✅ | ✅ | ✅ | 0.32 mód | 4.50 pt |
| D11_H | 40 | T2 | PIERCDO | 0.379 mm (4.48 pt) | L36.1 C+0.00 | ✅ | ✅ | ✅ | 0.24 mód | 4.50 pt |
| D11_H | 40 | CATÁLOGO | EAN13 SUPER | 0.379 mm (4.48 pt) | L36.1 C+0.00 | ✅ | ✅ | ✅ | 0.24 mód | 4.50 pt |
| D11_H | 40 | CATÁLOGO | EAN8 | 0.379 mm (4.48 pt) | L25.4 C+0.00 | ✅ | ✅ | ✅ | 0.24 mód | 4.50 pt |
| D11_H | 40 | CATÁLOGO | UPC-A | 0.379 mm (4.48 pt) | L36.1 C+0.00 | ✅ | ✅ | ✅ | 0.24 mód | 4.50 pt |
| D11_H | 40 | CATÁLOGO | UPC-E | 0.379 mm (4.48 pt) | L19.3 C+0.00 | ✅ | ✅ | ✅ | 0.23 mód | 4.50 pt |
| D11_H | 40 | CATÁLOGO | ALFANUM | 0.228 mm (2.69 pt) | L37.9 C+0.00 | ✅ | ✅ | ✅ | 0.44 mód | 2.50 pt |
| D11_H | 40 | CATÁLOGO | NUM 24 | 0.228 mm (2.69 pt) | L37.9 C+0.00 | ✅ | ✅ | ✅ | 0.44 mód | 2.50 pt |
| D11_H | 40 | CATÁLOGO | LARGO 27 | — | NO IMPRIME: El código es demasiado largo para esta etiqueta: cada barra delgada mediría 0.11 mm (mínimo 0.16 mm con NIIMBOT D11_H). Usa un código más corto o una etiqueta más larga. | | | | | |

La fila de EAN-13 "SUPER" se rechaza porque el código de prueba tenía mal el dígito verificador. La app hizo lo correcto. En la prueba se cambió al código válido.

## Riesgos que quedan (no se pueden cerrar sin la impresora real)

- **D110_M con rollo 12×40** usa barras delgadas de 1.95 puntos (0.24 mm). En la simulación se lee, pero está cerca del límite; sus recetas siguen "por confirmar".
- **Mientras Cornucopia tiene la conexión abierta (3 min)**, la app NIIMBOT y la app Ajuste no pueden conectarse. Usa **SOLTAR**; también se suelta sola al ir a la app NIIMBOT.
- **Conteo del rollo**: el aviso de menos de 15 etiquetas depende del chip, y ya vimos que el chip puede reportar otro total (186 contra 160 reales).
- **REPETIR o reimprimir desde el historial** usa la receta y el rollo de **ahora**, no los de entonces. La vista previa muestra cómo saldrá.
- El T2 de fábrica **MUSLFSCO** no tiene precio unitario y no genera código hasta que se capture.
- El modelo de papel térmico es una aproximación. El lector difícil real sigue siendo la prueba final.
