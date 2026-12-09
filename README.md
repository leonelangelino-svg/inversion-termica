# Inversión térmica

App Android que detecta inversión térmica a campo para frenar aplicaciones con drones por riesgo de deriva.

**Repositorio privado.** El código de la Kestrel se basa en documentación confidencial de Nielsen-Kellerman (LiNK Communications Protocol 355204, Weather Protocol 355207). No publicar.

## Qué lee

- **3 Xiaomi LYWSD03MMC** con firmware [pvvx](https://github.com/pvvx/ATC_MiThermometer) en formato BTHome v2 sin cifrar, a 0,5, 2,5 y 5 m. Se escuchan por escaneo BLE pasivo, sin conexión.
- **Kestrel 5500** por LiNK: viento, temperatura, humedad y Delta T. Si la Kestrel tiene modo privado, la app se autentica con su PIN (comando 130).

## Semáforo

| Estado | Cuándo |
| --- | --- |
| Frenar | Arriba ≥ 0,3 °C más caliente que abajo durante 2,5 min; viento < 3 km/h con aire estable; viento ≥ 20 km/h; Delta T > 10 |
| Precaución | Inversión formándose, perfil casi plano, viento bajo o alto, Delta T < 2 u 8 a 10, una hora antes de la puesta o después de la salida del sol, o un sensor sin datos |
| Aplicar | El resto |

Los umbrales se cambian en Ajustes. Son valores de partida, a ajustar a campo y con la normativa local.

## Estructura

- `core/`: lógica sin Android, con pruebas (BTHome, HDLC/LiNK, mediciones de la Kestrel, reglas, calibración, Delta T).
- `app/`: app Android (Jetpack Compose).

## Compilar

GitHub Actions compila el APK en cada push (`Compilar APK`) y lo deja como artefacto. Las pruebas de `core` corren sin SDK de Android:

```
./gradlew :core:test
```
