# Cornucopia

App Android para **calibrar la impresión directa** de códigos CODE 128 en la NIIMBOT D110_M
(etiquetas T14×50), sin pasar por la app oficial de NIIMBOT. Se instala junto a COD
(`mx.jorge.cornucopia` ≠ `mx.jorge.codt1`).

## Qué hace

- Dibuja el CODE 128 directamente a 8 puntos/mm (203 dpi), con la misma codificación que COD/Codg.
- Imprime tandas combinando **densidades (1–5)**, **largos de barras** y **reducción de barras**.
- Bordes **aserrados** (dithering Floyd–Steinberg) o lisos.
- Imprime en la etiqueta un texto pequeño con los parámetros (`#12 D3 L47 R0.05 ASE`).
- Historial en el teléfono para marcar qué etiquetas **lee / no lee** el lector.

## Parámetros

| Campo | Qué cambia |
|---|---|
| Densidad | Calor del cabezal (1 = claro, 5 = oscuro). |
| Largo de barras | Largo total del código en mm (COD usa 47). |
| Reducción | mm que se quitan a cada barra para compensar que el calor la engrosa. Negativo = engrosar. |
| Aserrado | Reparte las orillas fraccionarias en un borde dentado, como la app NIIMBOT. |

## Compilar

GitHub Actions compila en cada cambio a `main`; el APK queda en **Actions → último build → Artifacts → Cornucopia-debug-apk**.

`keystore/debug.keystore` es una llave de depuración fija (contraseña `android`) para que cada APK
nuevo se instale encima del anterior sin borrar el historial. No sirve para publicar en Play Store.

## Créditos

El módulo `niimbot-driver` viene de OpenNiimbot-NiimBridge (MIT). Ver `THIRD_PARTY_NOTICES.md`.
