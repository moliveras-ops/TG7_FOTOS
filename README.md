# TG7 Fotos

App Android para traer fotos de la Olympus Tough TG-7 al teléfono **por cable USB o por Wi-Fi** y guardarlas ya clasificadas:

```
Imágenes/TG7/<Planta>/<Equipo>/<Pared>/<Singularidad>/
```

## Compilar el APK (GitHub)
1. Crea un repositorio nuevo en GitHub (por ejemplo `TG7Fotos`).
2. Sube todo el contenido de esta carpeta, **incluida la carpeta `.github`**.
3. En la pestaña **Actions** se ejecuta "Compilar APK". Al terminar, descarga el artefacto `TG7Fotos-apk` e instala el `.apk` en el teléfono.

## Conexión por cable (recomendada, más rápida)
1. Conecta la TG-7 al teléfono: cable original + adaptador OTG (USB-A hembra a USB-C), o un cable USB-C a USB-C de datos.
2. En la pantalla de la TG-7 elige **MTP**.
3. Si Android pregunta, abre con **TG7 Fotos** y acepta el permiso USB. (En Xiaomi, Oppo o Motorola puede que haya que activar **OTG** en Ajustes.)
4. La app muestra "Cable USB" y las miniaturas. Por cable las fotos se guardan siempre en tamaño original.

## Conexión por Wi-Fi (sin cable)
1. En la TG-7: Menú ▸ Conexión con smartphone.
2. Conecta el teléfono a la red Wi-Fi de la cámara (botón **Wi-Fi** de la app). Si Android avisa "sin internet", elige **mantener la conexión**.
3. Toca **Conectar**. Por Wi-Fi puedes elegir el tamaño: Original, 2048, 1920, 1600 o 1024 px.

Si hay una cámara conectada por cable, la app usa el cable; si no, usa el Wi-Fi.

## Uso
1. Elige Planta, Equipo, Pared y Singularidad (botones − / + para pasar de AP 12 a AP 13).
2. Toca las fotos (el número indica el orden; la 1 suele ser la general) y luego **Guardar**.
3. La línea de estado muestra la velocidad (MB/s) en vivo y el resumen al terminar.
4. **Siguiente →** avanza a la próxima singularidad.

Las listas de plantas, equipos y paredes se editan con **Editar** (una por línea).
Las fotos ya guardadas quedan marcadas en verde; **Nuevas** selecciona solo las que faltan.
Mientras guarda, las miniaturas se pausan para no restar velocidad.

Requiere Android 10 o superior. Solo transfiere JPG (no RAW ni video).
