# Aeri Mobile

Cliente nativo de YouTube Music para Android, inspirado en el diseño y la estética de
[Aeri](https://github.com/grapedjuice/aeri), que antes se llamaba ytm-rs (y esta app, YTM-rs Mobile).
Es un proyecto aparte, no una versión oficial de Aeri. No es un port del código Rust ni un WebView:
la interfaz está escrita en Kotlin + Jetpack Compose y la música se reproduce con Media3/ExoPlayer.

## Descarga

Puedes descargar el archivo APK compilado de la aplicación directamente haciendo clic en [Descargar APK (última versión)](https://github.com/allejandro3/ytm-rs_but_movile/releases/latest/download/YTM-rs_movile.apk) o visitando los [Releases de GitHub](https://github.com/allejandro3/ytm-rs_but_movile/releases).

![Inicio](shots/31_final_cold_home.png)

## Funciones del MVP

- **Inicio** con el feed real de YouTube Music (`FEmusic_home`): "Escuchado recientemente",
  mezclas para ti, novedades y listas de la comunidad, con secciones horizontales.
- **Explorar**: álbumes y sencillos nuevos, listas de éxitos y artistas más escuchados del país, y los
  estados de ánimo y géneros de YouTube Music.
- **Búsqueda** de canciones, álbumes/playlists y artistas, con sugerencias e historial.
- **Reproducción real** de YouTube Music usando NewPipeExtractor para resolver el audio. Con
  una cuenta Premium se pregunta antes al reproductor web firmado (`player` de WEB_REMIX), que es el
  que devuelve su calidad (Opus o AAC de unos 256 kbps); después, a los demás reproductores que usa
  el cliente de escritorio, y por último al extractor.
- **Reproductor completo**: carátula, progreso, seek, aleatorio, repetir, anterior/siguiente, Me
  gusta y No me gusta. Tocar el nombre del artista abre su página.
- **Letras sincronizadas** desde LRCLIB, y desde la pestaña Letra de YouTube Music cuando LRCLIB no
  la tiene con tiempos: la línea que suena se resalta y la lista la sigue sola; tocar cualquier
  línea salta a ese momento. Si la fuente solo tiene texto sin tiempos, se muestra como letra
  normal. Se guardan en el teléfono, también al descargar una canción, así que se ven sin conexión.
  No hace falta cuenta.
- **Cola de reproducción editable** (nativa de Media3): salto directo a cualquier canción,
  reordenar arrastrando el asa de la izquierda o con Subir/Bajar, quitar una canción, vaciar la
  cola dejando solo la que suena, y **Deshacer** en el aviso de quitado o vaciado. Además,
  cualquier canción de las listas (búsqueda, artista, álbum/playlist, biblioteca) se puede
  **reproducir a continuación**, **añadir a la cola** o **empezar su radio** desde su menú ⋮,
  sin parar lo que suena.
- **Autoplay con la radio de YouTube Music**: cuando la cola llega a su última canción, la app
  pide la radio de esa canción a YouTube Music (`RDAMVM<id>` en `next`, como el cliente web) y la
  encola, así la música no se para nunca. Se pide mientras la última canción suena, no cuando ya
  ha terminado, para que no haya silencio entre una y otra. El interruptor está en la cola y en
  Ajustes, y viene activado.
- **Biblioteca sincronizada con la cuenta**: Me gusta y playlists se leen de la cuenta de Google
  (la playlist `LM` y la biblioteca de playlists), y un like o guardar una playlist se mandan
  a la cuenta al momento. Si no hay red, el cambio se guarda y se envía en la siguiente
  sincronización. Sin sesión, todo sigue siendo local.
- **Playlists propias**: desde el menú ⋮ de cualquier canción se puede crear una playlist con ella
  dentro, o añadirla a una que ya exista (las del teléfono y las de la cuenta, con marca en las que
  ya la contienen). Las playlists creadas aquí se pueden renombrar, reordenar sacando y añadiendo
  canciones, y borrar. Con sesión se crean también en la cuenta de YouTube Music (privadas), así
  que aparecen en la app y en el resto de clientes; sin sesión se quedan en el teléfono y funcionan
  igual.
- **Playlists de la cuenta editables**: las que son tuyas se pueden reordenar, renombrar y borrar, y
  se les quitan canciones, desde su propia página. Si la cuenta no acepta un cambio, la app lo dice y
  vuelve a mostrar lo que hay de verdad en ella.
- **No me gusta**: desde el reproductor o el menú ⋮. Se manda a la cuenta (o queda pendiente sin
  conexión), quita el Me gusta si lo tenía y deja la canción fuera de la radio automática.
- **Sonido parejo**: la normalización de volumen lleva cada canción al mismo nivel con lo que YouTube
  mide de ella (baja lo que haga falta y sube 6 dB como mucho). También se pueden saltar los
  silencios y, en los vídeos musicales, lo que no es música según
  [SponsorBlock](https://sponsor.ajay.app), al que no se le dice qué canción suena. Las tres cosas
  están en Ajustes y vienen desactivadas.
- **La cola no se pierde**: al volver a abrir la app sigue ahí, en pausa y donde se quedó.
- **Enlaces de YouTube Music**: compartir con la app el enlace de una canción, álbum, playlist o
  artista lo abre en ella. También se pueden abrir directamente; desde Android 12 hay que permitirlo
  en los ajustes del sistema (Aplicaciones › Aeri Mobile › Abrir de forma predeterminada).
- **Álbumes y artistas de la cuenta** en la Biblioteca, y, si se activa en Ajustes, lo que se escucha
  en la app también se guarda en el historial de YouTube.
- **Reproducción en segundo plano** con notificación multimedia y controles del sistema.
- **Directos de YouTube Music** (radios y streams en vivo): se reproducen por HLS, el reproductor
  muestra la insignia **EN VIVO** y no ofrecen descarga.
- **Biblioteca local**: Me gusta, escuchado recientemente, playlists guardadas e historial de búsquedas.
- **Detalle de álbum/playlist** con reproducción completa o aleatoria y guardado en la biblioteca.
- **Página de artista** real: cabecera del canal (banner, avatar verificado, suscriptores y
  descripción), canciones populares, álbumes y playlists del artista.
- **Descargas para escuchar sin conexión**: cualquier canción se baja a la memoria de la app
  (audio + carátula) desde la búsqueda, el artista, el álbum, el reproductor o la biblioteca;
  también hay un botón para bajarse un álbum o playlist enteros, y toda descarga en curso se
  puede cancelar. Un servicio en primer plano sigue descargando con la pantalla apagada y
  muestra el progreso y un botón **Cancelar** en la notificación. Se pueden copiar a la carpeta
  **Música/Aeri** una a una, todas a la vez desde la pestaña Descargas o automáticamente (Ajustes ›
  Descargas › Guardar copia en Música): ahí las ven otros reproductores y siguen aunque se
  desinstale la app.
- **Inicio de sesión con cuenta de Google** desde Ajustes (pantalla "Cuenta"): con la propia página
  de Google en una ventana de la app, pegando la sesión del navegador (cabecera `Cookie` o la
  exportación JSON de Cookie-Editor, también desde el móvil) o **entrando como invitado**, un perfil local sin
  cuenta que guarda la biblioteca y el último feed en el teléfono. La sesión se guarda en la app;
  cerrar sesión borra las cookies. Al entrar o salir de la cuenta, el Inicio se recarga de
  inmediato con la identidad nueva, y **Actualizar** fuerza una petición real aunque la anterior
  acabe de cargarse.
- **Selector de canal**: la sesión puede actuar como el canal propio de la cuenta o como
  cualquiera de sus canales de marca (Ajustes › Cuenta › Canal de YouTube Music), igual que el
  cliente de escritorio. Cada canal tiene su propia biblioteca e historial, así que el Inicio se
  vuelve a cargar al cambiar; además se puede elegir con cuál de las cuentas de Google iniciadas
  sesión actúa la app.
- **Ajustes**: tema sistema/oscuro/claro, seis colores de acento, cuenta Google y borrado de
  datos locales.

## Requisitos

- Android Studio con JDK 17 o superior (probado con el JBR de Android Studio).
- Android SDK Platform 37.0 y Build-Tools 36.0.0.
- Android 8.0 (API 26) o superior.

## Compilar

1. Crea `local.properties` con la ruta de tu SDK:

   ```properties
   sdk.dir=C\:\\Users\\TU_USUARIO\\AppData\\Local\\Android\\Sdk
   ```

2. Compila el APK de depuración:

   ```powershell
   $env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"
   .\gradlew.bat :app:assembleDebug
   ```

3. El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.

También puedes abrir la carpeta del proyecto directamente en Android Studio y ejecutar la
configuración `app`.

Las pruebas no necesitan teléfono, cuenta ni conexión (la red está simulada):

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

## Publicar

1. Sube `versionCode` (Android lo usa para saber qué versión es más nueva) y `versionName` en
   `app/build.gradle.kts`.
2. Crea `keystore.properties` en la raíz con la clave de siempre. Android solo instala una versión
   sobre otra si las dos llevan la misma firma, así que guárdala bien; el archivo no se sube a Git.

   ```properties
   storeFile=C:/ruta/a/tu-clave.jks
   storePassword=…
   keyAlias=…
   keyPassword=…
   ```

3. Genera el APK con `.\gradlew.bat :app:assembleRelease`. Queda firmado en
   `app/build/outputs/apk/release/app-release.apk`; sin ese archivo sale sin firmar y no se instala.
4. Al publicarlo en Releases, llámalo `YTM-rs_movile.apk`: el enlace de descarga de arriba usa ese
   nombre.

## Arquitectura

| Capa | Archivos | Responsabilidad |
| --- | --- | --- |
| Datos | `data/Models.kt`, `MusicRepository.kt`, `NewPipeDownloader.kt`, `Downloads.kt`, `Lyrics.kt`, `LibrarySync.kt` | Modelos, búsqueda, playlists, página de artista, sugerencias, resolución de audio, descargas offline con NewPipeExtractor, letras sincronizadas de LRCLIB y biblioteca sincronizada con la cuenta (Me gusta y playlists). |
| Persistencia | `data/LibraryStore.kt`, `Prefs.kt`, `LocalProfileStore.kt`, `FeedCache.kt` | Me gusta, recientes, playlists, búsquedas y preferencias en SharedPreferences; perfil de invitado y feed de Inicio guardado en disco. |
| Reproducción | `playback/PlaybackService.kt`, `YtmDataSourceFactory.kt`, `PlayerViewModel.kt`, `DownloadService.kt` | MediaSessionService, ExoPlayer, resolución perezosa de URLs `ytm://audio/<videoId>` y descargas en primer plano con notificación de progreso. |
| UI | `ui/YtmRoot.kt`, `ui/screens/*`, `ui/components/*` | Navegación por pestañas, mini reproductor, pantallas Compose y tema visual. |
| Tema | `ui/theme/*` | DM Sans, Figtree, rojo ytm-rs, esquemas claro/oscuro y acentos. |

Las canciones se encolan como elementos de Media3 con URI `ytm://audio/<videoId>`. Cuando
ExoPlayer va a abrir una canción, `YtmDataSourceFactory` pide a NewPipeExtractor una URL de
audio fresca y la sustituye en el `DataSource`. Así la cola, la notificación y el autoavance
funcionan de forma nativa sin resolver toda la playlist al abrirla.

La cola se edita sobre esa misma lista de Media3: `PlayerViewModel` expone `playNext`,
`enqueue`, `removeFromQueue`, `clearQueue`, `moveInQueue` (con semántica de *hueco*: 0 es
encima de la primera, como la cola de YouTube Music) y `undoLastQueueChange`, que guarda la
lista de `MediaItem`, el índice y la posición de antes del cambio y los restaura con
`setMediaItems`, de modo que la canción que sonaba sigue sonando desde donde estaba. Quitar la
canción que suena no se permite: no habría nada que la sustituyera. Cada cambio se anuncia una
vez como aviso en `YtmRoot` (Quitado de la cola / Cola vaciada / Se reproducirá a
continuación / Añadido a la cola) y los dos primeros ofrecen **Deshacer**; un cambio nuevo
descarta el deshacer anterior, porque la cola a la que volver ya no existe.

En `ui/screens/PlayerScreen.kt`, la hoja de la cola dibuja cada fila con su asa de arrastre
(`QueueDragHandle`, que solo arrastra tras una pulsación larga) y su menú ⋮
(`QueueRowMenu`). El arrastre usa `layoutInfo` de la `LazyColumn` para calcular a qué hueco ha
llegado la fila, mueve un solo sitio por gesto y desplaza automáticamente la lista cuando la
fila se acerca a un borde. Las filas van sin `key` propio a propósito: una cola puede tener la
misma canción dos veces y el gesto del asa debe sobrevivir al reorden de la propia fila. Las
canciones ya reproducidas se atenúan, y la que suena queda resaltada.

El autoplay usa la misma radio que el botón "Start radio" del cliente web: `POST next` con
`playlistId: RDAMVM<videoId>` y `params: wAEB8gECeAE%3D` (`InnerTube.radio`), más sus páginas de
continuación. Se pide cuando la cola está en su última canción (`topUp`, desde
`onMediaItemTransition`) y no cuando ya ha parado, y cuando la respuesta llega con la cola ya
agotada se salta a la primera canción nueva con `seekToDefaultPosition`: un player dejado en
`STATE_ENDED` reproduciría desde el principio la canción acabada.

Las playlists propias viven en `data/PlaylistStore.kt` (`myplaylist://<id>` las direcciona igual
que `playlist?list=` direcciona una de la cuenta) y se editan con los mismos verbos del cliente
web: `playlist/create`, `browse/edit_playlist` con `ACTION_ADD_VIDEO`, `ACTION_REMOVE_VIDEO`,
`ACTION_SET_PLAYLIST_NAME` y `ACTION_REMOVE_VIDEO_BY_VIDEO_ID`, y `playlist/delete`. Un cambio se
hace en el teléfono primero y en la cuenta después; sin sesión la parte de la cuenta no ocurre y
la playlist local es la verdad. Las que la cuenta ya tiene se marcan preguntando a
youtube.com (`playlist/get_add_to_playlist`), que es el único que dice qué playlists contienen una
canción: esa petición se firma como cliente WEB (nombre, versión y origen propios) y, si falla, no
arrastra la sesión consigo porque el diálogo sigue sirviendo sin las marcas.

Una playlist se lee de su propia página de YouTube Music (`InnerTube.playlistPage`), que trae todas
las canciones, el `setVideoId` de cada una y, si es de la cuenta, la cabecera editable. Mover una
canción es `ACTION_MOVE_VIDEO_BEFORE` con el `setVideoId` de la que queda detrás, o sin él para
mandarla al final, como en el cliente de escritorio. Los cambios se mandan de uno en uno y en orden.
Los álbumes y los mixes siguen leyéndose con NewPipeExtractor.

`playback/PlaybackExtras.kt` acompaña al reproductor: aplica el volumen de cada canción
(`LoudnessStore`), salta los tramos de `SponsorBlock`, guarda la cola (`QueueStore`) y avisa al
historial de la cuenta. Explorar se lee con `InnerTube.moods`, `newAlbums` y `charts`, y los enlaces
los interpreta `data/MusicLink.kt`.

`MusicRepository.resolveAudio` decide a qué reproductor de YouTube se pide cada canción, en el mismo
orden que el cliente de escritorio, y `data/AudioClient.kt` guarda con qué identidad hay que abrir
cada URL. Para el audio de Premium, `InnerTube.audioStream` pide el `player` firmado con la marca de tiempo del
reproductor web y `data/WebPlayerDecoder.kt` resuelve los dos retos de la URL (`sig` y `n`) con el
solucionador EJS de yt-dlp (`assets/ejs`), el mismo que usa el cliente de escritorio. Se ejecuta en
el motor de JavaScript del WebView del sistema, sin red ni archivos, y prepara cada versión del
reproductor una sola vez. Antes de usar la URL se comprueba que responde también pasado el primer
megabyte, que es donde YouTube corta las que no quiere servir enteras; si no, sigue el extractor.

La página de artista se monta igual que NewPipe: se lee la ficha del canal
(`ChannelInfo`, que trae banner, avatar, verificación y suscriptores) y sus pestañas
`albums` y `playlists`; las canciones salen de la pestaña `tracks` si existe o, si no, de una
búsqueda de YouTube Music filtrada por el nombre del artista. Los títulos se normalizan para
quitar la repetición del artista y los sufijos de marketing ("Coldplay - Yellow (Official
Video)" pasa a "Yellow"), como hace YouTube Music. Si ese canal no tiene nada (pasa con muchos
«- Topic»), las listas salen de la página del artista en YouTube Music (`InnerTube.artistLists`).

Las descargas usan el mismo modelo de cola. `DownloadManager` resuelve la URL de audio con
NewPipeExtractor y la copia con OkHttp a `filesDir/downloads/<id>.m4a` (más una carátula local),
guardando los metadatos en JSON. Al abrir una canción, `YtmDataSourceFactory` entrega el archivo
local si existe y solo pide una URL fresca cuando no está descargada, así que la cola, la
notificación y el autoavance funcionan igual con y sin conexión. Nada de esto necesita permisos
de almacenamiento: vive en el espacio privado de la app.

Cada descarga guarda su `Call` de OkHttp: el botón de progreso de una fila (o el de la cabecera
de un álbum) cancela la llamada y borra el archivo `.part`, de modo que una descarga a medias
nunca aparece como canción disponible. Los álbumes y playlists se encolan y se descargan una
detrás de otra.

La cola la ejecuta `playback/DownloadService`, un servicio en primer plano de tipo `dataSync`:
mantiene la descarga con la app en segundo plano o la pantalla apagada y publica en la
notificación el título en curso, el avance del lote ("3 de 13") y un botón **Cancelar**. Al
terminar o cancelarse, el servicio se detiene y retira la notificación automáticamente.

`data/Lyrics.kt` pide las letras a [LRCLIB](https://lrclib.net) por título, artista y duración (con
búsqueda de respaldo y limpiando sufijos como «(Official Video)») y acepta LRC sincronizado o texto
plano. Si no la tiene con tiempos, la busca en la pestaña Letra de YouTube Music, sin mandar la
cuenta. Lo encontrado se guarda en `filesDir/lyrics` (las 500 últimas, más las de las canciones
descargadas); que falle la conexión no se recuerda como «no tiene letra». El
`PlayerViewModel` las carga una vez por canción y `ui/screens/LyricsSheet.kt` resalta la línea
actual, hace auto-scroll y salta al momento de la línea que se toca.

La sesión de Google se guarda en `data/SessionStore.kt` (cookies de YouTube, tomadas en
`ui/screens/LoginScreen.kt`). Esas cookies viajan en cada petición a YouTube: las manda
`NewPipeDownloader` al extractor y las firma `data/InnerTube.kt` con `SAPISIDHASH` para las
llamadas propias de YouTube Music (feed `FEmusic_home` y perfil de cuenta).
El perfil de invitado vive aparte, en `data/LocalProfileStore.kt`: no es una sesión y no tiene
cookies. El último feed de Inicio que cargó la app se guarda en `data/FeedCache.kt` y se sirve
cuando YouTube no responde, de modo que el Inicio sigue disponible sin conexión. Al cambiar de
identidad se borran la copia en memoria y la de disco, y una petición antigua que llegue tarde ya
no puede sobrescribirlas con el feed de la identidad anterior.
Un `Track` marcado como directo se encola con `MimeTypes.APPLICATION_M3U8`, así que
`DefaultMediaSourceFactory` abre un `HlsMediaSource`: el manifiesto y los segmentos se resuelven
con el mismo `YtmDataSourceFactory` (que solo transforma las URI `ytm://`).

La pantalla de inicio de sesión ofrece solo las puertas que dejan un estado usable:

1. **Iniciar sesión con Google**. `ui/screens/GoogleSignInWindow.kt` abre la página de Google en un
   WebView, como hace el cliente de escritorio, espera a que llegue a music.youtube.com y toma las
   cookies de YouTube. La ventana enseña siempre de qué dominio es la página, no se hace pasar por
   otro navegador y borra sus propias cookies al cerrarse. Google puede rechazarla según la cuenta;
   para eso siguen las otras dos.
2. **Pegar la sesión del navegador**. Desde el móvil: instala Firefox para Android, añade la
   extensión Cookie-Editor (código abierto), abre music.youtube.com con la sesión iniciada y
   exporta las cookies como «Header string» (o en JSON); pégalas en la app. Desde un ordenador:
   F12 → Red → una petición a music.youtube.com → cabecera `Cookie`. La pantalla trae los dos
   tutoriales y valida que existan `SID`/`HSID` y `SAPISID` antes de guardar.
3. **Entrar como invitado**: un perfil local sin cuenta. La biblioteca ya era local y el feed de
   Inicio se guarda en `data/FeedCache.kt`, así que sigue ahí entre arranques y sin conexión.

No se usa Chrome Custom Tab: Chrome guarda sus cookies en su propio almacén y no deja una sesión
usable en la app. Tampoco Credential Manager ni OAuth: el ID token
que devuelve está pensado para autenticar contra tu propio backend y no sirve para la API de
InnerTube, que exige cookies de sesión de navegador (más el hash `SAPISIDHASH`).

Sin sesión, la app tampoco va como desconocida: guarda el token `visitorData` que Google emite
(endpoint `visitor_id`, y el que trae `responseContext` en cada respuesta) y lo manda en la
cabecera `X-Goog-Visitor-Id` y en `context.client.visitorData`, igual que el cliente web. Ese
token es del dispositivo y no de la cuenta, así que sobrevive al cierre de sesión, y es lo que
hace que las respuestas anónimas salgan completas y estables en vez de degradarse.

## Limitaciones conocidas

- Google decide si acepta el inicio de sesión en la ventana de la app: si rechaza una cuenta, hay
  que pegar la sesión del navegador (`Cookie`). Sin cuenta, la app funciona con el feed anónimo y la
  biblioteca local, y el último Inicio cargado queda guardado en el teléfono.
- YouTube puede limitar un tiempo las escuchas y descargas desde una conexión ("confirma que no eres
  un robot"). Con la sesión iniciada la app prueba otros reproductores, pero sin Premium la canción
  puede tardar unos segundos más en empezar, y si ninguno responde solo queda esperar o cambiar de red.
- Los directos no se pueden descargar (no son archivos, son emisiones HLS): el botón de descarga
  se sustituye por la insignia "EN VIVO".
- La letra de una canción que nunca se ha abierto ni descargado necesita conexión, y hay canciones
  que ninguna de las dos fuentes tiene. Los directos no tienen letra.
- Un vídeo privado, bloqueado por país o retirado muestra un mensaje en castellano, pero no se puede
  reproducir. Uno con restricción de edad necesita una cuenta mayor de edad y, en la práctica,
  Premium: a las demás YouTube no les entrega el audio completo por esta vía.
- La biblioteca se sincroniza al abrir la app y desde el botón de la pestaña Biblioteca, no al
  momento. Los Me gusta y No me gusta hechos sin conexión se mandan después; los cambios dentro de
  una playlist de la cuenta necesitan conexión.
- La calidad Premium depende de que YouTube no cambie su reproductor: si el solucionador deja de
  entenderlo, la app sigue sonando con la calidad de siempre hasta que se actualice.
- Las descargas viven en el almacenamiento privado de la app y se borran al desinstalarla, salvo las
  copiadas a Música/Aeri (Música/YTM antes del cambio de nombre). Esas copias ocupan espacio aparte y
  no se borran con la descarga.
- El volumen de una canción se conoce cuando YouTube la entrega: las descargadas con una versión
  anterior suenan sin igualar.

## Créditos y licencia

- Inspirado en **Aeri** (antes ytm-rs) de grapedjuice (GPL-3.0); se reutilizan el icono y la identidad
  visual que tenía como ytm-rs.
- Tramos que no son música: **SponsorBlock**, con los datos de su comunidad.
- Motor de extracción: **NewPipeExtractor** (GPL-3.0).
- Descifrado del reproductor web: **[yt-dlp/ejs](https://github.com/yt-dlp/ejs)** (Unlicense), que
  incluye **meriyah** (ISC) y **astring** (MIT); sus avisos van en los propios archivos.
- Reproducción: **AndroidX Media3 / ExoPlayer**.
- Tipografías: **DM Sans**, **Figtree** e **Inter** (SIL Open Font License).

Este proyecto no está afiliado a YouTube ni a Google. Usa datos públicos de YouTube Music y no
incluye publicidad ni elusión de contenido de pago; las descargas offline son copias locales de
pistas accesibles públicamente y solo sirven para escucharlas sin conexión. Por usar
NewPipeExtractor, el proyecto se distribuye bajo **GPL-3.0**.
