# Registro de cambios

Este proyecto es una versión derivada, de uso personal, de **Güemaps** (https://github.com/nesktf/guemaps),
distribuida bajo **GNU GPLv3** (ver `LICENSE`, sin modificar). Este archivo registra cada modificación
respecto del original, con su fecha, tal como pide la licencia.

## Origen

- Proyecto original: Güemaps 0.14.0 (`guemaps-master.zip`).
- sha256 del ZIP original: `c27495ee79979a263e16b1b92ec7df79b74795598b8a199f79255947d03a18df`
- El ZIP original se conserva sin modificar. El primer commit de este repositorio (`d37ec33`) es
  **idéntico** al contenido de ese ZIP y es el punto de retorno.

## Cómo revertir

Cada paso es un commit independiente.

- Ver el historial: `git log --oneline`
- Deshacer un paso (conservando el resto): `git revert <hash>`
- Ver exactamente qué cambió respecto del original: `git diff d37ec33 HEAD --stat`
- Mirar el proyecto tal como era el original (solo lectura): `git checkout d37ec33`
  y volver con `git checkout main`

## Reglas de trabajo

1. El ZIP original no se toca; se trabaja sobre una copia con historial git.
2. No se elimina ningún componente sin verificar antes sus dependencias y que el proyecto compile.
3. Cada etapa debe poder compilarse y probarse antes de pasar a la siguiente.
4. Solo se desarrolla lo pedido: mapa, colectivos, líneas, paradas, seguimiento y notificaciones.

## Etapa 1: base independiente

### 1.1 Proyecto independiente (2026-11-16)

Sin cambios de funcionamiento. La aplicación se comporta igual que Güemaps.

| Archivo | Cambio |
|---|---|
| `app/build.gradle.kts` | `applicationId`: `com.nesktf.guemaps` -> `ar.salta.colectivos`. `versionName`: `0.14.0` -> `0.1.0-saeta` |
| `app/src/main/res/values/strings.xml` | `app_name`: `Güemaps` -> `Colectivos Salta` |
| `app/src/main/res/values-es-rAR/strings.xml` | `app_name`: `Güemaps` -> `Colectivos Salta` |
| `README.md` | Aviso de versión derivada al inicio (el texto original queda intacto debajo) |
| `docs/CAMBIOS.md` | Archivo nuevo (este registro) |

Decisiones:

- **No se renombra el paquete Kotlin** (`namespace = "com.nesktf.guemaps"`). Renombrarlo tocaría unos 60
  archivos sin ningún beneficio funcional y haría perder la atribución al autor original. El
  `applicationId` y el `namespace` son independientes en Gradle.
- Con otro `applicationId`, la app se instala **junto** a Güemaps (no la reemplaza) y tiene su propia
  base de datos y preferencias.
- Otros textos que todavía dicen "Güemaps" (pantalla de carga, "Acerca de", textos de compartir) no se
  tocan en este paso. Se resuelven en las etapas de identidad visual y de poda.
- Los vínculos `guemaps://` y `guemaps.app` del manifiesto siguen igual hasta la poda de presets.

### 1.2 Registrador temporal de respuestas reales (2026-11-16)

Herramienta de diagnóstico para la Etapa 0 (verificación de datos reales). **No cambia el comportamiento
de la app** y solo actúa en compilaciones de depuración (las que genera el botón Run de Android Studio).

| Archivo | Cambio |
|---|---|
| `app/src/main/java/com/nesktf/guemaps/data/remote/RawResponseRecorder.kt` | Archivo nuevo: interceptor de OkHttp que copia las respuestas sin consumirlas |
| `app/src/main/java/com/nesktf/guemaps/data/remote/SaetaApiClient.kt` | +1 línea: `.addInterceptor(RawResponseRecorder)` |
| `app/src/main/java/com/nesktf/guemaps/GuemapsApplication.kt` | +1 import de `ApplicationInfo`, +1 import del registrador y un bloque de 3 líneas en `onCreate` |

Qué guarda: solo `gruposLineas`, `rutaLinea/{id}` y `posicionesBuses/{id}`. **No** guarda saldo de
tarjetas, captcha, cookies, ubicación del usuario ni ningún dato personal.

Dónde: `Android/data/ar.salta.colectivos/files/capturas/` en el teléfono.

- `catalogo.jsonl`: líneas y recorridos (una vez por inicio de la app). Tope: 40 MB.
- `posiciones.jsonl`: cada respuesta de posiciones, con hora. Tope: 20 MB.

Cada línea del archivo es un JSON: `{"t": hora en ms, "path": ..., "code": HTTP, "ms": demora, "body": "respuesta cruda"}`.

Se guarda en dos archivos con topes separados porque la primera sincronización descarga los recorridos de
todas las líneas y no debe dejar sin espacio a las posiciones, que son lo más importante.

Cómo quitarlo cuando ya no haga falta: `git revert <hash del commit 1.2>` (ver `git log --oneline`),
o borrar `RawResponseRecorder.kt`, la línea del interceptor en `SaetaApiClient` y el bloque en `GuemapsApplication`.

## Etapa 2: identidad visual SAETA

Referencia: capturas de la aplicación oficial SAETA instalada en el teléfono del usuario. Los colores se
midieron sobre esas capturas (valores aproximados, porque son JPEG). **No hay cambios de lógica**: no se
tocan datos, API, repositorios, ViewModels, Saldo (`ui/balance/*`), manifiesto ni Gradle.
Cada sub-paso es un commit independiente y se puede revertir por separado.

### 2.1 Tema y barra superior (2026-11-21)

| Archivo | Cambio |
|---|---|
| `ui/theme/Color.kt` | Se reemplazan los violetas de plantilla por la paleta SAETA (azul `#2D5495`, azul oscuro `#22457F`, naranja `#E1601E` / `#FB5605`, ámbar `#F7BA31`, rojo `#E50806`) y los esquemas claro y oscuro completos |
| `ui/theme/Theme.kt` | Esquemas de color nuevos. `dynamicColor` pasa de `true` a `false` por defecto (el color dinámico cambiaba con el fondo de pantalla) |
| `ui/theme/StatusBarIcons.kt` | Archivo nuevo: `WhiteStatusBarIcons()` deja blancos los íconos de la barra de estado mientras la barra azul está visible y restaura el valor del tema al salir |
| `ui/navigation/SaetaTopBar.kt` | Archivo nuevo: barra superior azul con título blanco y sombra. Solo usa APIs estables de Compose |
| `ui/navigation/AppNavigation.kt` | El espaciador de la barra de estado se reemplaza por `SaetaTopBar` (título según la pestaña) y se llama a `WhiteStatusBarIcons()`. La barra inferior de 4 pestañas no se toca |
| `res/values/strings.xml`, `res/values-es-rAR/strings.xml` | +1 texto: `topbar_title_map` = "Mapa de Líneas" |

Detalles de diseño:

- El **naranja es el color primario** de los componentes (íconos, enlaces, botones) y el **azul** es la
  barra superior y los contenedores secundarios, como en la app oficial, donde el azul es solo el
  encabezado y los acentos son naranjas.
- La pantalla **Saldo** hereda los colores nuevos por el tema, sin ningún cambio en su código.
- La pantalla de carga y "Acerca de" no se tocan (siguen con el aspecto de Güemaps).
- Para volver al color dinámico original: `dynamicColor = true` en `GüemapsTheme`, o revertir este commit.

### 2.2 Marcadores del mapa (2026-11-21)

| Archivo | Cambio |
|---|---|
| `ui/map/SaetaMarkers.kt` | Archivo nuevo con el dibujo de los marcadores estilo SAETA. Solo depende de las clases gráficas básicas de Android y de la densidad de pantalla |
| `ui/map/OsmMapView.kt` | `FastStopsOverlay` dibuja insignias en vez de círculos; los colectivos y el usuario usan los marcadores nuevos; recorridos más finos; colores del círculo de precisión |

Qué cambia en pantalla:

- **Paradas**: cuadrado ámbar (`#F7BA31`) con "P" blanca y sombra suave. Entre zoom 13 y 16 la insignia
  crece del 55% al 100% para que no tape las calles al alejar el mapa (en la app oficial se amontonan).
  La parada seleccionada es más grande, lleva un aro naranja (`#FB5605`) y se dibuja **encima** de las
  demás. Las paradas siguen ocultas con zoom menor a 13 y el radio de toque (28 dp) no cambia.
- **Colectivos**: pictograma azul oscuro (`#22457F`) visto de frente, con flecha de rumbo triangular
  grande y halo blanco para que se vea sobre cualquier recorrido. **Se mantiene el número de interno**,
  en una etiqueta del color de la línea (texto oscuro sobre colores claros para que se lea). Si tiene
  rampa, la etiqueta lleva el símbolo de accesibilidad. La etiqueta pasa arriba cuando el colectivo va
  hacia el sur, para no taparse con la flecha. El seleccionado lleva aro naranja.
- **Usuario**: punto azul (`#01458E`) con anillo blanco y halo; el círculo de precisión pasa a azul.
- **Recorridos**: trazo de 3,5 dp (antes 11 px) y rojo SAETA (`#E50806`) cuando no hay líneas activas.

Lo que NO cambia: posiciones, selección por toque, anclaje de los marcadores, lógica de zoom y de
límites del mapa, ViewModel. Las funciones originales (`createPrettyBusMarkerDrawable`,
`createPersonLocationBitmap`, `getCachedStopMarkerDrawable`) quedan en el archivo sin usarse, para que
revertir sea trivial. Se quitaron solo los miembros privados de `FastStopsOverlay` que dejaron de usarse.

Verificación: `SaetaMarkers.kt` y la clase `FastStopsOverlay` real se compilaron con Kotlin 2.2.10 contra
un entorno de prueba y se ejecutaron (dibujo a distintos zoom, parada seleccionada al frente, toques).

### 2.3 Paleta de líneas (2026-11-21)

| Archivo | Cambio |
|---|---|
| `ui/map/MapUiState.kt` | `BUS_LINE_PALETTE`: el primer color pasa a ser el rojo SAETA `#E50806` (antes `#35399D`) |
| `test/.../BusModelsTest.kt` | `testMaxSelectedLinesAndPaletteColors`: se actualizan las 5 aserciones a los colores nuevos |

Paleta anterior: `#35399D`, `#724829`, `#70B91A`, `#BE45B4`, `#F17614`, `#A12723`, `#F9C628`, `#3AAFD9`.
Paleta nueva: `#E50806`, `#35399D`, `#70B91A`, `#BE45B4`, `#3AAFD9`, `#724829`, `#F17614`, `#F9C628`.

- Todo el código usa `BUS_LINE_PALETTE.take(MAX_SELECTED_LINES)` (5), así que solo importan los primeros cinco
  colores: rojo SAETA, índigo, verde, magenta y celeste. Son bien distintos entre sí y del ámbar de las
  paradas y del naranja de la interfaz.
- Se quitó `#A12723` (rojo oscuro, demasiado parecido al rojo SAETA) y el naranja y el amarillo pasaron al final.
- **Es el único test existente que se modifica**, porque fija la lista de colores. Va en su propio commit
  para poder revertirlo junto con el cambio de paleta sin tocar nada más.
- Los colores no se guardan en las preferencias (se reasignan al restaurar las líneas), así que no hay
  datos guardados que migrar.

### 2.4 Selector de líneas (2026-11-21)

| Archivo | Cambio |
|---|---|
| `ui/map/MapScreen.kt` | Re-estilo de `SubgroupSectionHeader`, `BusLineItem`, `BusStopItem` y del título de la hoja de selección. +3 imports (`ArrowDropDown`, `ArrowDropUp`, `HorizontalDivider`) |

Qué cambia en pantalla (referencia: capturas 2 y 3 de la app oficial):

- **Título** de la hoja "Seleccionar Líneas" en naranja.
- **Subgrupos** (Corredor 1, 2, 3...): tarjeta blanca de esquinas redondeadas con sombra suave, título en
  negrita, y flecha naranja rellena (triángulo hacia abajo; hacia arriba si está expandido). Se quitó
  el ícono de carpeta. Se conserva el contador de líneas.
- **Líneas y paradas** de las listas: sin fondo gris, con **pin naranja** a la izquierda y un divisor fino
  debajo, como en la app oficial. Al seleccionar una línea sigue apareciendo el tilde con el color asignado
  y el fondo tintado (sin divisor), y se mantiene el límite de 5 líneas.
- Los **botones flotantes, las tarjetas del mapa, los chips, el buscador y la barra inferior** no se editan
  en este paso: ya usan los colores del tema (2.1) y toman solos el naranja y el azul.

Lo que NO cambia: la lógica de selección, la búsqueda, los chips de categorías (siguen siendo chips; no se
convierten en acordeón para no reestructurar), los composables de presets y QR (se eliminarán en la poda).
Quedan imports sin usar (`Folder`, `ExpandLess`, `ExpandMore`): solo producen advertencias.

## Etapa 3: selector de líneas en archivo propio y acordeones por categoría

Sin cambios en datos, API, repositorios, ViewModels, Saldo, seguimiento ni notificaciones. Los pasos 3.0
y 3.1 van juntos en un commit (3.1 es conservar el estilo de 2.4, que el movimiento no debe alterar) y
el paso 3.2 en otro.

### 3.0 y 3.1 Extraer el selector y conservar su estilo (2026-11-21)

| Archivo | Cambio |
|---|---|
| `ui/map/LinePickerSheet.kt` | Archivo nuevo (911 líneas): `LinePickerSheet` (la hoja inferior completa) y los composables `SubgroupSectionHeader`, `BusLineItem` y `BusStopItem`, movidos sin cambios |
| `ui/map/MapScreen.kt` | De 1800 a 985 líneas. El bloque del selector se reemplaza por una llamada a `LinePickerSheet`; se quitan los tres composables movidos |

**Es un movimiento puro.** `LinePickerSheet` recibe lo único que el bloque tomaba del cuerpo de `MapScreen`:

- `state: MapUiState`, `viewModel: MapViewModel`, `sheetState: SheetState`,
  `noOverscrollConnection: NestedScrollConnection`, `mapActions: MapActions`.
- Dos callbacks para las variables locales que el bloque modificaba: `onSavePresetRequested`
  (antes `showSavePresetDialog = true`) y `onDeletePresetRequested(preset)` (antes `presetToDelete = preset`).
  Esas dos variables y sus diálogos siguen en `MapScreen`.

Comprobación hecha: comparando como conjuntos de líneas el código original con la suma de los dos archivos
nuevos, de 1613 líneas de código solo difieren las 2 adaptadas a callbacks (más 33 líneas del contenedor:
documentación, firma, llamada y cierre). `LinePickerSheet` lleva `@OptIn(ExperimentalMaterial3Api::class)`
porque nombra el tipo `SheetState`, que es experimental en versiones recientes de Material 3.

**Estilo conservado (3.1):** título naranja, tarjetas blancas con sombra (`shadowElevation = 3.dp`) y
esquinas de 12 dp, flecha naranja rellena (`ArrowDropDown`/`ArrowDropUp`), pines naranjas
(`Icons.Default.Place`) y divisores finos (`HorizontalDivider`) siguen presentes, idénticos a 2.4.

### 3.2 Acordeones por categoría (2026-11-21)

| Archivo | Cambio |
|---|---|
| `ui/map/LinePickerSheet.kt` | Se quita el chip de cada categoría y la lista pasa a ser un acordeón por categoría. `SubgroupSectionHeader` acepta un `modifier` opcional (para la sangría). +4 imports de estado local |
| `ui/map/LinePickerLogic.kt` | Archivo nuevo: funciones puras `categoryLineCount`, `categoryContainsLine`, `defaultExpandedCategoryNames` y `toggledNames`. Sin Compose ni Android |
| `test/.../LinePickerLogicTest.kt` | Archivo nuevo: 14 tests JUnit de esas funciones, con un catálogo que imita las categorías de la app oficial |

Cómo queda el selector (referencia: capturas 1, 2 y 3 de la app oficial):

- Arriba siguen los chips **Activas**, **Ajustes** y **Todas** (los modos que ya existían). Los chips de
  categoría desaparecen.
- En **Todas**, cada categoría es una tarjeta (URBANO, METROPOLITANO, TRONCALES, SUMALAO, TRENES ARGENTINOS...)
  con su contador de líneas y la flecha naranja. Al abrirla se ven sus líneas directas (con 12 dp de sangría)
  y sus subgrupos (Corredor 1, 2...), que son tarjetas con 12 dp de sangría y sus líneas con 24 dp.
- **Las categorías salen de los datos de la API** (`extractCategories`): no hay nombres escritos a mano.
  Si la API cambia o agrega una categoría, aparece sola.
- **Apertura por defecto**: mientras el usuario no toque ninguna categoría, se abren las que contienen alguna
  línea elegida y, si no hay ninguna, la primera (la app oficial abre URBANO). Los toques posteriores
  mandan sobre el valor por defecto. Se reinicia cada vez que se abre la hoja.
- Los **subgrupos** siguen usando el estado `expandedSubgroups` del ViewModel, sin cambios.
- Separación entre tarjetas: de 10 dp a 8 dp, para que la lista anidada no quede tan espaciada.

Lo que NO cambia (comprobado contando las llamadas antes y después): buscador de líneas, búsqueda de paradas,
selección y deselección de líneas, límite de cinco, agregar una línea desde una parada, modos Activas y
Ajustes, presets, compartir y QR, y el ViewModel completo. `selectCategory` sigue existiendo en el ViewModel
(lo usan Activas, Ajustes y Todas); simplemente la interfaz ya no lo llama con un nombre de categoría.

Verificación hecha fuera de Android:

- Los 14 tests nuevos se compilaron y ejecutaron contra la lógica y los modelos reales: 14 pasan.
- Prueba de mutación: se rompió la lógica de tres maneras a propósito y los tests fallaron en cada caso.
- Se ejecutó el bloque real del `LazyColumn` con dobles de Compose en 7 escenarios (apertura por defecto,
  subgrupo expandido, categoría con líneas directas más subgrupo, cerrar, línea elegida, toques que llaman al
  ViewModel, catálogo vacío), comprobando orden, sangría, contadores y que no haya claves duplicadas
  (una clave duplicada en un `LazyColumn` cerraría la app).

## Etapa 4: completar la identidad visual del mapa (2026-11-30)

Sin cambios de lógica, datos, API, ViewModels ni Saldo. Se conservan los marcadores, los recorridos y la
paleta de líneas de la Etapa 2.

### 4.1 Auditoría y detalles pendientes del mapa

Revisión de los elementos de la pantalla del mapa:

| Elemento | Estado |
|---|---|
| Tema, barra superior, íconos de la barra de estado | Ya adaptado (Etapa 2) |
| Recorrido rojo fino, paradas "P", colectivos con flecha, punto del usuario, paleta de líneas | Ya adaptado (Etapa 2), se conserva |
| Selector de líneas con acordeones | Ya adaptado (Etapas 2 y 3) |
| Tarjeta superior de líneas activas | **Ajustada ahora** |
| Tarjeta del colectivo seleccionado | **Ajustada ahora** (solo las esquinas) |
| Botones flotantes del mapa | **Ajustados ahora** |
| Aviso al seleccionar una parada | **Ajustado ahora** |
| Atribución de OpenStreetMap | **Agregada ahora** |
| Banner sin conexión, indicadores de carga, avisos de cantidad de colectivos, fichas de líneas activas | Revisados: ya toman los colores del tema (naranja y azul), sin cambios |
| Pantalla de carga y ventana de arranque (logo de Güemaps) | Fuera del mapa: no se tocan |

| Archivo | Cambio |
|---|---|
| `ui/map/OsmAttribution.kt` | Archivo nuevo: "© OpenStreetMap contributors" sobre el mapa, abajo al centro, con fondo blanco translúcido; al tocarla abre la página de copyright de OpenStreetMap |
| `ui/map/MapScreen.kt` | Tarjeta superior: esquinas de 12 dp (como los acordeones), sombra de 4 dp, sin borde, título en naranja. Tarjeta del colectivo: esquinas de 12 dp. Los 8 botones flotantes comparten forma (esquinas de 12 dp) y elevación (3 dp, 6 dp al presionar). Aviso de parada: ahora blanco con pin naranja (antes oscuro). Margen inferior de los avisos de 16 a 22 dp para dejar lugar a la atribución. Se llama a `OsmAttribution` |
| `ui/map/LinePickerSheet.kt` | Color de respaldo de las líneas sin color asignado: `#35399D` a `#E50806` (rojo SAETA, primer color de la paleta). Solo se usa cuando falta el dato |

Comprobación: los botones usan los parámetros `shape` y `elevation` de `FloatingActionButton` y los nombres de
`FloatingActionButtonDefaults.elevation`, verificados contra el código fuente de Material 3.

## Etapa 5: limpieza de funciones

Se eliminan las funciones que ya no se necesitan, **una por una y cada una en su commit**. Antes de borrar
cada archivo se buscaron todas sus referencias en el resto del proyecto (código, tests y recursos) y después se
repitió la búsqueda para confirmar que no quedó ninguna referencia colgante. En cada paso se comprobó además
que **Saldo sigue intacto**: sus archivos son idénticos al original de Güemaps, y también lo son las funciones
de la API, la base de datos y el repositorio que usa, incluidas las que usa de forma indirecta.

La base de datos **no cambia de versión** (sigue en 6): las instalaciones nuevas ya no crean las tablas de
funciones eliminadas, y en las que ya existen esas tablas quedan sin uso y sin efecto.

### 5.1 Noticias (2026-11-30)

| Estado | Archivo |
|---|---|
| Eliminado | `data/local/NewsImageCache.kt` |
| Eliminado | `data/model/NewsModels.kt` |
| Eliminado | `data/remote/NewsScraperClient.kt` (el que desactivaba la validación TLS) |
| Eliminado | `data/repository/NewsRepository.kt` |
| Eliminado | `ui/news/NewsScreen.kt`, `ui/news/NewsViewModel.kt` |
| Eliminado | `test/.../NewsParsingTest.kt` (7 tests de una función eliminada) |
| Modificado | `GuemapsApplication.kt`: se quitan los 3 `lazy` de noticias y sus imports |
| Modificado | `data/local/GuemapsDatabase.kt`: se quita la tabla `news_articles` (constantes, `CREATE TABLE`) y las 6 funciones de noticias |
| Modificado | `ui/navigation/AppNavigation.kt`: se quita la pestaña, el ViewModel, la insignia de no leídas, el título y la tarea de carga de noticias |

Quedan sin referencia (se eliminan en 5.7): los textos `news_*`, `nav_news` y `splash_task_news`.

### 5.2 Puntos de venta (2026-11-30)

| Estado | Archivo |
|---|---|
| Eliminado | `ui/sellingpoints/SellingPointsMapView.kt`, `SellingPointsScreen.kt`, `SellingPointsViewModel.kt` |
| Modificado | `data/model/BusModels.kt`: se quitan `SellingPoint`, `sanitizeSellingPointCoordinates` y `SellingPointResponse` |
| Modificado | `data/remote/SaetaApiClient.kt`: se quita `fetchSellingPoints` (endpoint `getPuntosVenta`) y su import |
| Modificado | `data/repository/BusRepository.kt`: se quita `getSellingPoints` |
| Modificado | `data/local/GuemapsDatabase.kt`: se quita la tabla `selling_points` (9 constantes, `CREATE TABLE`, el `DROP` de `onUpgrade` para versiones anteriores a la 5) y sus 2 funciones |
| Modificado | `test/.../BusModelsTest.kt`: se quitan 3 tests de puntos de venta (quedan 23; se conserva el de tarifas, que es de Saldo) |
| Modificado | `ui/navigation/AppNavigation.kt`: se quita la pestaña, el ViewModel, el título y la tarea de carga |

Quedan sin referencia (se eliminan en 5.7): los textos `selling_points_*`, `nav_selling_points` y
`splash_task_selling_points`, y los íconos `ic_atm` e `ic_store` si nadie más los usa.
`ConfigResponse` y `TarifaItem` (tarifas, de Saldo) siguen intactos, igual que `fetchConfig`.

### 5.3 Favoritos de líneas (2026-11-30)

Era código sin conectar a ninguna pantalla (estado, repositorio y tabla sin ninguna interfaz que los usara).
**Los favoritos de tarjetas de Saldo no se tocan** (`favorite_cards`, `addFavoriteCard`, etc.).

| Estado | Archivo |
|---|---|
| Modificado | `ui/map/MapUiState.kt`: se quitan `favoriteLines` y `favoriteLineCodes` |
| Modificado | `ui/map/MapViewModel.kt`: se quitan `loadFavoriteLines` y `toggleFavoriteLine` |
| Modificado | `data/repository/BusRepository.kt`: se quitan `getFavoriteLines`, `toggleFavoriteLine` e `isFavoriteLine` |
| Modificado | `data/local/GuemapsDatabase.kt`: se quita la tabla `favorite_bus_lines` (5 constantes, `CREATE TABLE`) y sus 4 funciones |

### 5.4 Presets, compartir, QR y enlaces (2026-11-30)

Se eliminan juntos porque estaban entrelazados: los enlaces y el QR cargaban presets, y todo vivía en un
bloque contiguo del `MapViewModel`.

| Estado | Archivo |
|---|---|
| Eliminado | `ui/share/QrScannerScreen.kt`, `ui/share/SharePresetScreen.kt` |
| Eliminado | `util/PresetShareUtils.kt` (incluía `SharedPresetPayload`) |
| Eliminado | `test/.../PresetShareUtilsTest.kt` (5 tests de una función eliminada) |
| Modificado | `ui/map/MapViewModel.kt`: se quitan 16 funciones (`loadPresets`, `savePresets`, `saveCurrentPreset`, `deletePreset`, `enrichFlatLines`, `enrichPayloadWithCatalog`, `loadPreset`, `loadPresetPayload`, `openShareCurrentActiveLines`, `openShareStoredPreset`, `closeSharePreset`, `setQrScannerOpen`, `handleScannedQr`, `handleIncomingUri`, `confirmLoadIncomingPreset`, `dismissIncomingPresetConfirmation`), la llamada en `init`, 6 imports y el fragmento de preset entrante dentro de `loadBusGroups` |
| Modificado | `ui/map/MapUiState.kt`: se quitan `presets`, `incomingPresetForConfirmation`, `activePresetForSharing` e `isQrScannerOpen` |
| Modificado | `data/local/MapPreferences.kt`: se quitan `loadPresets`, `savePresets`, su clave y Gson. **Se conserva** la persistencia de las líneas seleccionadas |
| Modificado | `data/model/BusModels.kt`: se quitan `BusPreset` y `computeLineCodesHash` |
| Modificado | `test/.../BusModelsTest.kt`: se quitan 2 tests de presets (quedan 21) |
| Modificado | `ui/map/LinePickerSheet.kt`: se quitan el chip y la vista **Ajustes** (lista de presets) y, en **Activas**, los botones Guardar preset, Compartir y Escanear QR; queda **Limpiar**, a todo el ancho. La función ya no recibe los dos callbacks de presets |
| Modificado | `ui/map/MapScreen.kt`: se quitan los diálogos de guardar, borrar e importar preset, el composable `SavePresetDialog` y sus estados locales |
| Modificado | `ui/navigation/AppNavigation.kt`: se quitan las pantallas de compartir y escáner QR, el manejo de enlaces entrantes y sus parámetros |
| Modificado | `MainActivity.kt`: se quita el manejo de enlaces entrantes (`onNewIntent`, `handleIntentData`) |
| Modificado | `AndroidManifest.xml`: se quitan el permiso `CAMERA`, la declaración de cámara y los dos filtros de enlaces (`guemaps://` y `guemaps.app`). Quedan solo internet, estado de red y ubicación |
| Modificado | `app/build.gradle.kts`, `gradle/libs.versions.toml`: se quitan ZXing y CameraX (5 dependencias, 2 versiones, 5 alias) |

El selector queda con dos modos: **Activas** y **Todas** (acordeones por categoría).
En las instalaciones que ya existen quedan sin uso las preferencias `bus_presets_json`; no tienen efecto.

### 5.5 Acerca de y aviso inicial (2026-11-30)

| Estado | Archivo |
|---|---|
| Eliminado | `ui/about/AboutScreen.kt` (510 líneas: créditos, licencia, enlaces) |
| Eliminado | `ui/notice/NoticeDialog.kt` (aviso inicial y `NoticePreferences`) |
| Eliminado | `test/.../NoticePreferencesTest.kt` |
| Modificado | `ui/navigation/AppNavigation.kt`: `MainAppContent` sin los estados de Acerca de y del aviso (misma estructura de pantalla, ya sin envoltorio extra) y sin pasar `onOpenAbout` a Saldo |
| Modificado | `ui/map/MapScreen.kt`: se quitan el parámetro `onOpenAbout` y el botón flotante de Acerca de |

**Saldo (`ui/balance/*`) no se modifica.** Su pantalla declara `onOpenAbout` con valor por defecto (`{}`), así que
la navegación simplemente deja de pasárselo. Consecuencia que conviene saber: el ícono de información (ⓘ) del
encabezado de Saldo **sigue visible pero ya no hace nada**, porque su destino (Acerca de) se eliminó. Quitarlo
requiere tocar la pantalla de Saldo; queda pendiente de tu decisión. Por la misma razón se conserva el texto
`action_about` (lo usa ese ícono).

La atribución de OpenStreetMap queda visible sobre el mapa (Etapa 4), así que la licencia de los datos del
mapa sigue cumplida sin la pantalla de créditos.

### 5.6 Navegación: el mapa como pantalla principal (2026-11-30)

| Estado | Archivo |
|---|---|
| Modificado | `ui/navigation/AppNavigation.kt`: se quita la barra inferior de pestañas; `MainAppContent` muestra el mapa y abre Saldo desde la barra superior. Los imports se reducen a los que realmente se usan |
| Modificado | `ui/navigation/SaetaTopBar.kt`: nuevos parámetros opcionales `onBack` (flecha de volver) y `actions` (botones a la derecha). Sin ellos se ve igual que antes |
| Modificado | `app/build.gradle.kts`, `gradle/libs.versions.toml`: se quita `navigation-compose` (ningún archivo la importaba) |

Cómo se llega a Saldo ahora (necesario porque Saldo se conserva y la barra inferior desaparece):

- En el mapa, la barra azul tiene a la derecha un ícono de tarjeta que abre **Saldo**.
- En Saldo, la barra azul muestra una flecha de volver y el título "Saldo"; la flecha y el botón atrás del
  sistema vuelven al mapa. En el mapa, el botón atrás cierra la app, como antes.
- Sin barra inferior, el mapa ocupa toda la pantalla hasta la barra de navegación del sistema (el `Scaffold`
  reserva ese margen solo).
- La pantalla de Saldo no se modifica: sigue mostrando su propio encabezado "Consulta de Saldo" debajo de la
  barra azul, igual que cuando era una pestaña.

### 5.7 Recursos que quedaron sin uso (2026-11-30)

Regla aplicada: solo se borra un recurso si se usaba **antes** de la poda (commit `ce3e219`) y **ahora no lo usa
nadie**, ni el código ni los XML. Los recursos que ya estaban sin uso antes de la poda no se tocan, salvo los 8
restos de funciones eliminadas que se listan abajo. No hay lookups dinámicos por nombre (`getIdentifier`).

| Estado | Recurso |
|---|---|
| Eliminado | `drawable/ic_atm.xml`, `drawable/ic_store.xml` (solo los usaba el mapa de puntos de venta) |
| Eliminado | `drawable-nodpi/pic_fumo.webp` (587 KB) y `drawable-nodpi/pic_gh_icon.webp` (53 KB), de la pantalla Acerca de |
| Modificado | `values/strings.xml` y `values-es-rAR/strings.xml`: se quitan **109 textos** cada uno (209 a 100) y 5 comentarios de sección que quedaron vacíos |

Los 109 textos son: 101 que dejaron de usarse con la poda (`about_*`, `news_*`, `selling_points_*`, `share_preset_*`,
`scanner_*`, `notice_dialog_*`, `incoming_preset_*`, el resto de `line_picker_*` de presets, `nav_news`,
`nav_selling_points`, `nav_routes`, `splash_task_news`, `splash_task_selling_points`, y los genéricos `action_accept`,
`action_cancel`, `action_delete`, `action_save`) más 8 restos que ya estaban sin uso (`news_detail_title`,
`news_error_format`, `scanner_title`, `line_picker_empty_presets_title`, `line_picker_favorite_added`,
`line_picker_favorite_removed`, `line_picker_preset_deleted`, `line_picker_preset_saved`).

Se conservan, aunque ninguna pantalla los use hoy:

- `map_arrival_*`, `map_time_*`, `map_arrives_in`, `map_bus_stopped`, `map_calculating_time`: los necesitará la información de llegada.
- `balance_error_*`: son de **Saldo**.
- `action_about`: lo usa el ícono ⓘ de Saldo.

Comprobación: todos los textos y drawables referenciados existen en ambos idiomas, sin claves duplicadas ni
diferencias entre los dos archivos.

## Actualización de identidad: Mi Bondi

- Se actualizó el nombre visible de la aplicación y de la marca de inicio a **Mi Bondi**.
- Se reemplazó el ícono de Güemaps por un ícono propio de colectivo en azul y naranja, incluyendo recursos adaptativos y variantes por densidad.
- Se simplificó el README y se retiró su contenido promocional de créditos y donaciones. Se conservaron las referencias al proyecto de origen, la licencia GPL-3.0 y las atribuciones de terceros.
- No se modificaron `applicationId`, paquete Kotlin, API, modelos, repositorios, base de datos ni funcionalidades.
