# INGEDRONES METEO

App Android que detecta inversión térmica a campo para frenar aplicaciones con drones por riesgo de deriva.

**Repositorio privado.** El código de la Kestrel se basa en documentación confidencial de Nielsen-Kellerman (LiNK Communications Protocol 355204, Weather Protocol 355207). No publicar.

## Qué lee

- **3 SwitchBot Indoor/Outdoor (W3400010)**, a 0,5, 2,5 y 5 m. Se escuchan por escaneo BLE, sin conexión, sin Hub y sin cambiarles el firmware. Resolución: 0,1 °C.
- También **Xiaomi LYWSD03MMC** con firmware [pvvx](https://github.com/pvvx/ATC_MiThermometer) en formato BTHome v2 sin cifrar.
- **Kestrel 5500** por LiNK: viento, temperatura, humedad y Delta T. Si la Kestrel tiene modo privado, la app se autentica con su PIN (comando 130); si estaba vinculada a otro teléfono, la libera y la vincula a este. En **Equipos > Diagnóstico de conexión** se ve en qué paso falla y se puede enviar.

## Semáforo

| Estado | Cuándo |
| --- | --- |
| Frenar | Arriba ≥ 0,3 °C más caliente que abajo durante 2,5 min; viento < 3 km/h con aire estable; viento ≥ 20 km/h; Delta T > 10 |
| Precaución | Inversión formándose, perfil casi plano, viento bajo o alto, Delta T < 2 u 8 a 10, una hora antes de la puesta o después de la salida del sol, o un sensor sin datos |
| Aplicar | El resto |

Los umbrales se cambian en Ajustes. Son valores de partida, a ajustar a campo y con la normativa local.

## Registro de trabajos

Pestaña **Trabajo**: Iniciar (cliente, lote, hectáreas del lote), Pausa con motivo, Reanudar y Fin (hectáreas realizadas y notas). Mientras dura el trabajo la app guarda cada minuto el semáforo, las 3 temperaturas, viento, Delta T, temperatura, humedad y la posición GPS del teléfono, más cada cambio del semáforo. Cada trabajo se exporta como:

- **Informe PDF** para el productor (resumen del clima, gráfico de viento y semáforo, pausas y eventos).
- **Planilla CSV** (separador `;`, coma decimal, hora local y UTC ISO 8601) para cruzar con los registros de vuelo del DJI AGRAS T50 (SmartFarm exporta los vuelos en Excel con fecha y hora; los logs sincronizados por terceros traen el recorrido en KML). El cruce se hace por ventana de tiempo y posición.

Los trabajos quedan en la memoria interna del teléfono (`files/trabajos/*.json`).

## Estructura

- `core/`: lógica sin Android, con pruebas (SwitchBot, BTHome, HDLC/LiNK, mediciones de la Kestrel, reglas, calibración, Delta T).
- `app/`: app Android (Jetpack Compose).

## Compilar

GitHub Actions compila el APK en cada push (`Compilar APK`) y lo deja como artefacto. Las pruebas de `core` corren sin SDK de Android:

```
./gradlew :core:test
```
