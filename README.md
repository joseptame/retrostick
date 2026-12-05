# RetroStick

Convertir un **Xiaomi Mi TV Stick** (o una tele Android) en una consola retro para jugar a **mis propios juegos originales dumpeados**: NES, Super Nintendo, Game Boy, Game Boy Color, Game Boy Advance, Mega Drive, Master System, Nintendo 64, Neo Geo y PlayStation. Con:

- Un **menú de la TV propio** (*RetroStick Launcher*): pestañas por consola y «Seguir jugando», portadas, fichas con tráiler y capturas, partidas, tiempo jugado y logros (diseño: `docs/maquetas/inicio-stick.png`). Puede ser la pantalla de inicio del stick, si se elige (5.5).
- La colección guardada en **Google Drive**, sincronizada automáticamente con el stick (juegos y partidas).
- Una **webapp en el móvil** (PWA) para subir copias, elegir qué juegos están en cada stick, gestionar las partidas y la cuenta de RetroAchievements.
- **RetroShop** en la tele: el catálogo de cada consola para bajar juegos con el mando (8.2l).
- **Retro Ajustes**: mandos, sincronización, espacio, botones, actualizaciones, informe al administrador…
- **Sticks de otras personas**: cada una con su Google Drive y su usuario de la webapp (invitación del administrador); un asistente instala todo en un stick nuevo sin PC (5.0).

> **Cambio de especificación (2026-11-03):** el menú de la TV ya no es Daijishō sino un launcher propio que replica la maqueta. Retro Ajustes deja de ser una app aparte y pasa a ser parte del launcher.

> **Para Claude Code:** este documento es la especificación completa del proyecto. Léelo entero antes de empezar. Trabaja por fases (sección 9) y no pases a la siguiente sin cumplir los criterios de aceptación de la actual. Cuando algo esté marcado como **⚠️ VERIFICAR**, compruébalo en el dispositivo real (por ADB), en la documentación o en el código fuente oficial antes de darlo por bueno. No inventes nombres de paquete, claves de configuración ni intents.

---

## Índice
1. [Reglas del proyecto](#1-reglas-del-proyecto)
2. [Hardware y limitaciones](#2-hardware-y-limitaciones)
3. [Arquitectura](#3-arquitectura)
4. [Google Drive: estructura de carpetas](#4-google-drive-estructura-de-carpetas)
5. [Stick: instalación y configuración](#5-stick-instalación-y-configuración)
6. [Emuladores (RetroArch)](#6-emuladores-retroarch)
7. [PWA del móvil](#7-pwa-del-móvil)
8. [RetroStick Launcher (Android TV)](#8-retrostick-launcher-android-tv)
9. [Plan de trabajo por fases](#9-plan-de-trabajo-por-fases)
10. [Estructura del repositorio](#10-estructura-del-repositorio)
11. [Diseño visual](#11-diseño-visual)
12. [Problemas conocidos y soluciones](#12-problemas-conocidos-y-soluciones)

---

## 1. Reglas del proyecto

- **Nunca** se suben ROMs, imágenes de disco, BIOS ni partidas guardadas al repositorio. Viven solo en el Google Drive del usuario. El `.gitignore` debe bloquear explícitamente `*.gb *.gbc *.gba *.bin *.cue *.chd *.iso *.img *.pbp *.m3u *.srm *.sav *.state* *.zip *.7z`.
- **No se descarga ni se distribuye ninguna BIOS.** La de PS1 la extrae el usuario de su propia consola. Si no existe, se usa la BIOS HLE integrada en PCSX ReARMed.
- **Buscar juegos (archive.org):** la pestaña "Buscar" sirve para localizar **copias de seguridad de juegos que el usuario ya posee en formato físico** y subirlas a su Drive. No se usa para descargar juegos que no se tienen: eso puede infringir derechos de autor, y la responsabilidad es del usuario. El código solo consulta la API pública de archive.org y descarga el archivo que el usuario elige explícitamente.
- Las **portadas** se cargan en tiempo de ejecución desde `libretro-thumbnails` y no se guardan en el repo. Las de `docs/maquetas/img/` son solo para las maquetas.
- **Idioma:** la interfaz de la PWA y del launcher va en **español**. El código y los comentarios pueden ir en inglés.
- **Secretos:** nada se escribe en el código ni se sube al repo.
  - Cliente OAuth de TV (stick y PWA): `android/local.properties` en el PC y `VITE_GOOGLE_CLIENT_ID` /
    `VITE_GOOGLE_CLIENT_SECRET` en Vercel. El secreto de este tipo de cliente no es confidencial (va dentro del APK y de la web).
  - Acceso a la PWA: `AUTH_USER`, `AUTH_PASSWORD` y `AUTH_SECRET`, variables secretas de Vercel.

---

## 2. Hardware y limitaciones

| | |
|---|---|
| Dispositivo | Xiaomi Mi TV Stick (1080p), chip **Amlogic S805Y** |
| CPU | 4× Cortex-A53 |
| GPU | Mali-450: **solo OpenGL ES 2.0, sin Vulkan** |
| RAM | 1 GB |
| Almacenamiento | 8 GB (unos 4–5 GB libres) |
| Sistema | **Android TV 9**, espacio de usuario de **32 bits (armeabi-v7a)** (comprobado) |
| Conectividad | Wi-Fi ac, Bluetooth 4.2, un micro-USB que también sirve de alimentación (OTG con adaptador alimentado) |

**Consecuencias:**
- Hay que instalar las **builds de 32 bits** de RetroArch y de los núcleos (`armeabi-v7a`).
- Nada que necesite GLES 3 o Vulkan. Shaders solo ligeros (GLSL, de una pasada).
- **Consolas:** NES, SNES, GB, GBC, GBA, Mega Drive, Master System, N64 (a velocidad completa con el núcleo GLES2 y el renderizado en un hilo, 6.1), Neo Geo y PS1. **Excluidas por rendimiento:** NDS, PSP y Dreamcast.
- Mandos del usuario: **DualSense (PS5)** y **Switch Pro Controller**. En Android 9 se emparejan por Bluetooth pero no tienen mapeo nativo, así que necesitan *autoconfig* o reasignación en RetroArch. DualShock 4 y los mandos de Xbox funcionan sin configuración.
- **Otros aparatos probados:** Mi TV Stick y Mi TV Stick 4K con **Android 11** (mandos con otros códigos, 8.2g) y una tele Xiaomi con **Android 10** (Mali-G52, OpenGL ES 3, 8.2i). Lo que cambia entre ellos lo detecta el launcher en el propio aparato, no por la versión de Android.

---

## 3. Arquitectura

```
📱 PWA (móvil) ──Drive API v3──► ☁️ Google Drive /Retro
                                    ├── Coleccion/      (toda la colección; no se sincroniza)
                                    ├── JugandoAhora/   (lo que debe estar en el stick)
                                    ├── Partidas/       (saves + states + estado del stick)
                                    └── Config/         (BIOS del usuario, configuración)
                                              │
                              sincronización propia del launcher (en el stick)
                                              ▼
📺 Mi TV Stick
   ├── /storage/emulated/0/ROMs/      ← JugandoAhora (Drive → stick, en espejo)
   ├── /storage/emulated/0/Partidas/  ← Partidas (bidireccional, sin borrar)
   ├── RetroStick Launcher (app propia = pantalla de inicio de Android)
   │     ├── secciones por consola, portadas, partidas, tiempo jugado
   │     └── pestaña Retro Ajustes (mando, sincronización, Wi-Fi, ajustes)
   └── RetroArch 32 bits (com.retroarch.ra32) + núcleos (6.1): FCEUmm, Snes9x 2010, Gambatte, mGBA,
         Genesis Plus GX, Mupen64Plus-Next, FinalBurn Neo, PCSX ReARMed
```

- **La PWA no habla con el stick.** Solo ordena archivos en Drive. El stick se pone al día en su próxima sincronización.
- **"Poner un juego en el stick"** = mover el archivo de `Coleccion/<consola>/` a `JugandoAhora/<consola>/` (cambiar el *parent* en Drive). **"Quitarlo"** = devolverlo a `Coleccion/`.
- **Las partidas nunca se borran** del Drive al quitar un juego. Por eso viven en una carpeta aparte.
- **Estado del stick:** el launcher escribe `Partidas/.stick/status.json` (espacio libre, hora de la última sincronización, mando conectado). La sincronización del launcher lo sube y la PWA lo lee para la pestaña "Stick". Desde la 1.25.5 cada stick escribe el suyo, `status-<id>.json` (con `id`, `name` —el nombre del dispositivo en Android— y `autoRoms`), y la pestaña "Stick" muestra uno por stick; el espacio de la PWA se mide con el que descarga `JugandoAhora`. `status.json` solo se lee si no hay ninguno nuevo. Con varios sticks, la Colección de la PWA elige de qué stick habla (y la ficha la sigue), y al descargar o subir un juego se elige Solo Drive, un stick o todos: el principal lo recibe por `JugandoAhora`, un stick que elige sus juegos con una petición `Retro/Config/stick/pedido-<id>-<hora>.json` ({console, file, add}) que aplica y borra en su siguiente sincronización (1.25.7; el estado de cada stick lista sus juegos en `games`). Desde la 1.25.8: cada stick sincroniza solo su propio `status-<id>.json` (borra las copias de los demás), así que *Olvidar este stick* en la pestaña Stick (manda su estado y sus pedidos a la papelera) dura hasta que ese stick vuelva a sincronizar; los pedidos que descargan algo usan la tarjeta de progreso del inicio y se borran cuando el juego ya está; con RetroStick en pantalla el stick mira cada minuto si hay pedidos; antes de abrir un juego trae de Drive las partidas (hasta 8 s), para seguir en un stick lo guardado en otro; las copias de `Retro/Copias` llevan el id y el nombre del stick y cada stick conserva sus 4; la Colección y las subidas avisan cuando un juego no cabe en el stick.

---

## 4. Google Drive: estructura de carpetas

```
Retro/
├── Coleccion/
│   ├── nes/ snes/ gb/ gbc/ gba/ md/ sms/ n64/ neogeo/ psx/
├── JugandoAhora/
│   ├── (las mismas consolas)
├── Partidas/
│   ├── saves/          ← RetroArch savefile_directory  (*.srm)
│   ├── states/         ← RetroArch savestate_directory (*.state, *.state.auto)
│   └── .stick/status.json
├── Copias/             ← copias del stick (Backup.kt, 8.2m), las 4 últimas de cada stick
└── Config/
    ├── ra.json         ← cuenta de RetroAchievements (8.2c)
    ├── stick/          ← pedidos de la webapp a cada stick
    └── bios/           ← BIOS del usuario (gb_bios.bin, gbc_bios.bin, gba_bios.bin, scph5502.bin, bios_E.sms, bios_MD.bin), subidas desde la app (Stick → Pantallas de inicio); el stick las copia a RetroArch/system
```

- Los nombres de carpeta de consola (`nes`, `snes`, `gb`, `gbc`, `gba`, `md`, `sms`, `n64`, `neogeo`, `psx`) son fijos. Los usan la PWA y el launcher.
- Los archivos de juego se nombran según **No-Intro** (cartuchos) o **Redump** (PS1). Así funcionan las portadas automáticas.
  Ejemplo: `Pokemon - Edicion Esmeralda (Spain).gba`.
- **PS1:** formato preferido `.chd` (un archivo por disco, 30–50 % más pequeño que el .bin/.cue, el mismo juego). Para juegos de varios discos, `.m3u` + discos en la misma carpeta. Para pasar a CHD los que están en .bin/.cue, ver 5.6.
- La PWA crea esta estructura la primera vez que se usa, si no existe, y guarda los IDs de las carpetas (en `appProperties` de la carpeta `Retro` y en caché en `localStorage`).

---

## 5. Stick: instalación y configuración

### 5.0 Stick nuevo sin PC: el asistente de bienvenida (launcher 1.24)
Para el stick de otra persona (con su propio Google Drive y su usuario de la web), sin ADB:
1. Instalar el launcher una vez (por ejemplo con la app «Downloader» y el enlace
   `https://github.com/joseptame/retrostick/releases/download/stick/launcher.apk`). Desde la 1.30.1 instalarlo **no cambia la pantalla de inicio** ni hace que Android pregunte
   «¿qué launcher?»: el filtro HOME está en el alias `HomeAlias` (`HomeApp.kt`), que se apaga en el primer arranque si
   RetroStick no era ya la pantalla de inicio. Se elige en Retro Ajustes → Inicio → «Pantalla de inicio».
   **Google Play Protect lo bloquea** («Aplicación no segura bloqueada», porque apunta a Android 9): pulsar
   «Más detalles» → «Instalar igualmente». Lo mismo pasa luego con RetroArch y RetroStick Núcleos dentro del asistente,
   que lo explica en pantalla. El instalador de Android deja el cursor en «Cancelar» y, al acabar, en «Abrir»: hay que
   elegir «Instalar» y después «Listo» (comprobado en un Mi TV Stick con Android 11 el 2026-11-15).
2. Al abrirse, el asistente (`SetupActivity`, `Setup.kt`) lo hace todo desde la versión «stick» de GitHub: instala
   RetroArch 1.22.2 y **RetroStick Núcleos**, abre RetroArch una vez para que cree su configuración, lo cierra y copia
   el paquete de configuración. Solo hay que pulsar A cuando Android pide confirmar una instalación o un permiso.
3. Después, como siempre: conectar su Drive y vincular el stick con la web (Retro Ajustes).

- **Android 10 y posteriores no dejan volver solo a RetroStick** tras el primer arranque de RetroArch (una app en
  segundo plano no puede ponerse delante si no es la pantalla de inicio: «Background activity start» en el registro).
  El asistente avisa sobre RetroArch durante unos dos minutos («Sal de RetroArch con el botón Inicio y abre
  RetroStick»), y como recuerda que empezó (`Setup.markStarted`) al volver a abrir RetroStick sigue donde se quedó
  hasta terminar (`Setup.needed`).

- **Núcleos sin pasar por RetroArch:** RetroArch solo instala núcleos en su carpeta privada desde su menú. «RetroStick
  Núcleos» (`android/cores`) es una app sin código que lleva los núcleos como bibliotecas nativas (`lib<núcleo>.so`);
  Android las deja en su carpeta `lib`, que cualquier app puede cargar, y el launcher le pasa a RetroArch esa ruta en
  `LIBRETRO` (`Setup.corePath`). Comprobado el 2026-11-13 con Pokémon Rojo en el stick del administrador. Los sticks
  instalados a mano (`install.ps1`) siguen con los núcleos de RetroArch.
- **Paquete de configuración:** `node stick/config-pack.mjs` lo saca del stick del administrador (solo lectura): la
  carpeta `RetroArch/config` sin los archivos de un juego concreto, los perfiles de mando, los marcos y las claves de
  `retroarch.cfg` que difieren de `retroarch.cfg.orig`, sin nada personal (cuenta de RetroAchievements, contraseñas).
  **Los botones** son los del repositorio (`stick/retroarch/remaps`, uno por núcleo), nunca los que el administrador
  eligió en Retro Ajustes → Botones: el paquete del 13/11/2026 llevó los suyos de PlayStation (✕ y ○ cambiados) a los
  sticks nuevos; la 1.30.4 quita ese archivo una vez donde nadie lo tocó (`Setup.dropPackPsxButtons`). NES de
  fábrica: ✕/△ = A (saltar), ○/□ = B (correr), como lo usa el usuario.
- **Publicar:** `node stick/publish-stick.mjs` sube a la versión «stick» RetroArch, los núcleos
  (`node android/cores/fetch-cores.mjs` y `./gradlew :cores:assembleDebug` antes), la configuración y el launcher, y
  `setup.json` al final. `android/publish-update.mjs` publica el launcher en Drive y también aquí: todos los sticks
  buscan las actualizaciones primero en GitHub.
- **Después del asistente** (`Setup.checkUpdates`, al mostrarse el launcher, como mucho cada media hora): unos núcleos
  nuevos (sube `versionCode` en `android/cores/build.gradle.kts`) se ofrecen como una actualización; un paquete de
  configuración nuevo se aplica solo y sustituye únicamente los archivos que ese stick no ha cambiado (recuerda el
  SHA-256 de lo que escribió en `config-files.json`). Los botones (`config/remaps`) no se actualizan nunca: cada stick se
  queda con los suyos aunque el administrador cambie los de su mando; solo una consola sin botones todavía recibe los
  del paquete.
- RetroArch para Android 1.22.2 no trae las órdenes por red (`network_cmd_enable`, falta `HAVE_COMMAND` al compilar),
  así que no se puede manejar su menú desde el launcher.

### 5.1 Preparar ADB (desde el PC con VS Code)
1. En el stick: *Ajustes → Preferencias del dispositivo → Información →* pulsar 7 veces en **Compilación**.
2. *Opciones de desarrollador →* activar **Depuración USB**. En Android TV esto suele habilitar también ADB por red en el puerto 5555. ⚠️ VERIFICAR
3. Anotar la IP del stick (*Ajustes → Red*).
4. En el PC:
   ```bash
   adb connect <IP_STICK>:5555
   adb devices          # aceptar el aviso de depuración en la TV
   adb shell getprop ro.product.cpu.abilist
   adb shell getprop ro.build.version.release
   ```

### 5.2 Script de instalación `stick/install.sh` (y `install.ps1` si el PC es Windows)
Debe ser **idempotente** (se puede ejecutar varias veces) y hacer:

1. Comprobar la conexión ADB y la arquitectura. Abortar con un mensaje claro si no es lo esperado.
2. Descargar e instalar los APK (en `stick/apks/`, ignorado por git):
   - **RetroArch 32 bits.** Build estable del buildbot de libretro (`buildbot.libretro.com/stable/<versión>/android/`). El APK de 32 bits suele llamarse `RetroArch_ra32.apk`. ⚠️ VERIFICAR el nombre y el paquete instalado (`adb shell pm list packages | grep -i retroarch`).
   - **RetroStick Launcher.** APK compilado en la fase 4 (`android/app/build/outputs/apk/...`).
3. Crear las carpetas: `/storage/emulated/0/ROMs/{gb,gbc,gba,psx}`, `/storage/emulated/0/Partidas/{saves,states,.stick}`, `/storage/emulated/0/RetroArch/system`.
4. Copiar la configuración de RetroArch (sección 6) a su ruta. Ruta verificada: `/storage/emulated/0/Android/data/com.retroarch.ra32/files/retroarch.cfg` (accesible por ADB). Hacer **copia de seguridad** del cfg existente antes de sobrescribirlo.
5. Copiar los archivos de opciones de núcleo y los *remaps* o *autoconfig* de los mandos.
6. **Opcional, con confirmación explícita:** sustituir el launcher (sección 5.5).
7. Mostrar al final una lista de **pasos manuales pendientes** (descarga de núcleos, conectar Google Drive en Retro Ajustes, etc.).

> Los núcleos (`.so`) se instalan en el directorio interno de la app, al que ADB no puede escribir sin root. **Paso manual:** en RetroArch, *Menú principal → Actualizador en línea → Descargar núcleos →* Gambatte, mGBA y PCSX ReARMed. Después, *Actualizar archivos de información de núcleos* y *Actualizar autoconfiguraciones de mandos*. Si hay alguna forma fiable de automatizarlo sin root, se puede proponer.

### 5.3 Sincronización con Google Drive (dentro del launcher)
> **Cambio (2026-11-03):** FolderSync no se puede instalar desde la Play Store del stick ("Tu dispositivo no es
> compatible") y su documentación dice que Android TV no está soportado. La sincronización la hace el propio launcher
> (`DriveSync.kt`).

- **Inicio de sesión:** flujo de Google para TV: el stick muestra un código y el usuario lo introduce en
  `google.com/device` desde el móvil. Cliente OAuth de tipo *TV y dispositivos de entrada limitada*
  (`docs/google-cloud.md`). Ese flujo **solo admite `drive.file`/`drive.appdata`**.
- **Partidas** (`Retro/Partidas/{saves,states,.stick}` ↔ `/Partidas/...`): en los dos sentidos, gana el más reciente,
  **nunca borra**. Las subidas actualizan el mismo archivo de Drive (conserva las revisiones para la PWA).
- **Juegos** (`Retro/JugandoAhora/<c>` → `/ROMs/<c>`): descarga lo que hay en Drive y **borra solo los juegos que
  descargó él mismo** (lista en las preferencias de la app). Los juegos copiados a mano al stick se suben a
  `JugandoAhora/<c>`.
  **Otro stick con la misma cuenta** (en su primera sincronización `JugandoAhora` ya tiene juegos que él no tiene):
  no descarga nada solo. Los juegos de `JugandoAhora` salen en cada consola marcados «Drive», como los de la
  colección, y se bajan uno a uno sin mover nada en Drive; quitar uno de ese stick no lo quita de los demás, y lo
  que se le copia a mano va a `Coleccion/<c>`. Se cambia en *Retro Ajustes → Cuenta de Drive*.
- **Cuándo:** solo con el launcher en pantalla (nunca durante una partida): al volver a él si la última sincronización
  tiene más de 1 minuto, cada 15 minutos y con *Retro Ajustes → Sincronizar ahora*. Se cancela entre archivos al
  lanzar un juego.
- Crea la estructura de la sección 4 si no existe. Con `drive.file` **solo ve lo creado por RetroStick**: una carpeta
  `Retro/` creada a mano en la web de Drive no se usa.

### 5.4 Menú de la TV
Lo da el launcher propio (sección 8). Sustituye a Daijishō, que ya no se usa.

### 5.5 Arranque directo en el menú de juegos
RetroStick puede ser la pantalla de inicio (el stick arranca en él y Home vuelve a él), pero **solo si se elige**: el
filtro `HOME` está en el alias `HomeAlias` (`HomeApp.kt`), que el primer arranque apaga salvo que RetroStick ya fuera
el inicio. Así, instalarlo no cambia el launcher de nadie ni hace que Android pregunte «¿qué launcher?» (1.30.1).
- Se elige en Retro Ajustes → Inicio → «Pantalla de inicio» (enciende el alias y abre la ventana de Android; si en esa tele es una pantalla vacía,
  `EmptyStubActivity`, como en el Android 9 de Xiaomi, abre el selector «¿qué launcher?»); al
  apagarlo, o si se sale de esa ventana sin elegir, el alias se apaga y vuelve el launcher de la tele.
- Al actualizar desde una versión anterior, un Android 9 que tenía RetroStick como inicio puede preguntar una vez qué
  launcher usar (lo que recordaba era `MainActivity`): elegir RetroStick → «Siempre».
- En el stick del administrador el launcher de Google está desactivado (`docs/dispositivo.md`) y **FLauncher**
  (`me.efesser.flauncher`) **se conserva** como salida de emergencia («Otras apps»).
- Por ADB:
  ```bash
  adb shell cmd package set-home-activity com.retrostick.launcher/.HomeAlias
  # Revertir a FLauncher:
  adb shell cmd package set-home-activity me.efesser.flauncher/.MainActivity
  ```
- **Requisito previo:** desde la pestaña Retro Ajustes se puede abrir *Ajustes de Android* (`android.settings.SETTINGS`, verificado). Incluir el comando de reversión en `docs/` y en la salida del script.

### 5.6 PlayStation de .bin/.cue a CHD
- `node stick/psx-to-chd.mjs [--device <ip:5555>] [--dry-run]` convierte en el PC los `ROMs/psx/*.cue` del stick:
  baja el .cue y sus pistas, hace el CHD con **chdman** (de MAME: `CHDMAN=<ruta>`, `stick/tools/chdman.exe` o en el
  PATH), lo sube con el mismo nombre (partidas, estados y trucos siguen valiendo), cambia los `.m3u` y borra el .cue y
  sus .bin del stick.
- En la siguiente sincronización el launcher hace lo mismo en Drive (`DriveSync.replaceWithChd`, 1.30.0): los .bin/.cue
  van a la papelera de Drive y sube el CHD, para no volver a bajarlos.
- RetroShop ya baja en CHD todo lo que existe así (8.2k); solo vienen en .bin/.cue los juegos de PS1 en español que no
  existen en CHD en ningún sitio.

---

## 6. Emuladores (RetroArch)

### 6.1 Núcleos
| Consola | Núcleo | Carpeta |
|---|---|---|
| NES | FCEUmm | `/ROMs/nes` |
| Super Nintendo | Snes9x 2010 (más ligero que Snes9x actual; el S805Y no mueve bien el actual). Sin RetroAchievements: no admiten este núcleo (sus juegos desbloquean «Warning: Unsupported Core») | `/ROMs/snes` |
| Game Boy | Gambatte | `/ROMs/gb` |
| Game Boy Color | Gambatte | `/ROMs/gbc` |
| Game Boy Advance | mGBA (alternativa: gpSP si algún juego va lento) | `/ROMs/gba` |
| Mega Drive | Genesis Plus GX (se instala desde el Actualizador en línea de RetroArch) | `/ROMs/md` |
| Master System | Genesis Plus GX | `/ROMs/sms` |
| Nintendo 64 | Mupen64Plus-Next, versión GLES2 (`mupen64plus_next_gles2`, se instala desde el Actualizador en línea). Con el renderizado en un hilo aparte va a velocidad completa en el stick (Mario Kart 64 a 60 FPS, Super Mario 64 a 50, comprobado el 2026-11-11); ajustes en `stick/retroarch/core-options/Mupen64Plus-Next/` | `/ROMs/n64` (`.z64`, también `.n64` / `.v64`) |
| Neo Geo | FinalBurn Neo (`fbneo`), en modo Neo Geo AES europea (`fbneo-neogeo-mode = "AES_EUR"`, sin monedas). Va a 59-60 FPS (Metal Slug y KOF '98, comprobado el 2026-11-12). Cada juego es un romset con su nombre corto (`mslug.zip`, la colección de Cylum en archive.org); `NeoGeoNames.kt` (generado con `pwa/scripts/neogeo-names-kt.py`) da su nombre real. Necesita la BIOS `neogeo.zip` del usuario con los volcados actuales (se sube desde la app, Stick → Pantallas de inicio, y se comprueba por los CRC de dentro) | `/ROMs/neogeo` (`.zip`, con `neogeo.zip` al lado) |
| PlayStation | PCSX ReARMed | `/ROMs/psx` |

### 6.2 `stick/retroarch/retroarch.overrides.cfg`
No se sustituye el `retroarch.cfg` entero: el script **fusiona** estas claves en el existente, con un script que sustituye o añade líneas `clave = "valor"`. ⚠️ VERIFICAR cada clave contra la versión instalada (generar un `retroarch.cfg` limpio y comparar).

```ini
# Directorios
savefile_directory = "/storage/emulated/0/Partidas/saves"
savestate_directory = "/storage/emulated/0/Partidas/states"
system_directory = "/storage/emulated/0/RetroArch/system"
savefiles_in_content_dir = "false"
savestates_in_content_dir = "false"
sort_savefiles_enable = "false"
sort_savestates_enable = "false"

# Guardado
savestate_auto_save = "true"
savestate_auto_load = "false"   # desde el título; «Continuar…» en Detalles lo activa para esa partida
autosave_interval = "10"
savestate_thumbnail_enable = "false"

# Vídeo (Mali-450 / GLES2)
video_driver = "gl"
video_threaded = "true"
video_vsync = "true"
video_smooth = "false"
video_scale_integer = "true"
video_shader_enable = "false"

# Audio
audio_latency = "96"

# Rendimiento
rewind_enable = "false"
run_ahead_enabled = "false"

# Menú y controles
menu_driver = "ozone"
input_menu_toggle_gamepad_combo = "4"     # Start + Select ⚠️ VERIFICAR valor
input_autodetect_enable = "true"
pause_nonactive = "true"
config_save_on_exit = "false"             # para que la configuración del repo no se pise
```

**Atajos con el mando** (botón de atajos = Select). Los índices de botón dependen del mando, así que se definen en el *autoconfig* o se documentan para asignarlos una vez desde el menú:
- Select + Start → menú
- Select + R1 → guardar estado · Select + L1 → cargar estado
- Select + R2 → avance rápido (mantener)

### 6.3 Opciones de núcleo (`stick/retroarch/core-options/*.opt`)
⚠️ VERIFICAR los nombres exactos en el código de cada núcleo o en el `.opt` que genera RetroArch.

**Gambatte (GB/GBC)**
- Paleta GB: verde clásico de la DMG (configurable).
- Corrección de color GBC: activada.
- **Mezcla de fotogramas / LCD ghosting: activada** (transparencias por parpadeo).
- Bordes: desactivados (se usan overlays).

**mGBA (GBA)**
- Corrección de color: activada (pantalla de GBA).
- **Interframe blending: activado.**
- Reloj en tiempo real (RTC): automático (Pokémon Rubí/Zafiro/Esmeralda).

**PCSX ReARMed (PS1)**
- Dynarec: activado.
- Renderizado en hilo: activado si existe la opción.
- Resolución interna: original (sin mejoras).
- Salto de fotogramas: desactivado.
- BIOS: usa la del usuario (`system/scph5502.bin`, verificado con una SCPH-7502 v4.1 E el 2026-11-09) si es una
  versión conocida; si no, la HLE (8.2d). Documentar en `docs/bios-ps1.md` cómo extraerla de una PS1 propia
  (FreePSXBoot + volcador), **sin enlaces a descargas de BIOS**.

### 6.4 Overlays y marcos
Marcos propios que imitan cada consola (diseño en `docs/maquetas/marcos.html`; de ahí salen los PNG de
`stick/retroarch/overlays/retrostick/`, 1920×1080 con un hueco transparente donde va el juego).

| Consola | Juego en pantalla | Override por carpeta |
|---|---|---|
| Game Boy / Color | 960×864 (×6, píxeles perfectos) | `config/Gambatte/gb.cfg`, `gbc.cfg` |
| Game Boy Advance | 1440×960 (×6, píxeles perfectos) | `config/mGBA/gba.cfg` |
| NES / Super Nintendo / Mega Drive / Master System / Nintendo 64 / Neo Geo / PlayStation | 1440×1080 (toda la altura, 4:3) | `config/FCEUmm/nes.cfg`, `config/Snes9x 2010/snes.cfg`, `config/Genesis Plus GX/{md,sms}.cfg`, `config/Mupen64Plus-Next/n64.cfg`, `config/FinalBurn Neo/neogeo.cfg` (marco en `docs/maquetas/marco-neogeo.svg`), `config/PCSX-ReARMed/psx.cfg` |

- Son *overrides* de carpeta de contenido: RetroArch carga `config/<Núcleo>/<nombre de la carpeta>.cfg` después del
  del núcleo, así GB y GBC (los dos con Gambatte) llevan marcos distintos.
- Tamaño fijo con `aspect_ratio_index = "23"` (personalizado). En RetroArch 1.22 `custom_viewport_x/y` son
  desplazamientos **desde el centro**, por eso valen 0 (comprobado con capturas en el stick el 2026-11-08).
- Cada marco tiene dos overlays (con marco / vacío). **Clic en el panel táctil** del DualSense
  (`input_overlay_next_btn = "106"`) cambia entre ellos. No se usa Select + R1: con un botón de atajos todos los atajos
  pedirían Select, y R1/L1 ya son avance rápido y guardado en GB/GBC.
- Para cambiar un marco: editar `marcos.html`, exportar los PNG y copiarlos con `install.ps1`.

### 6.5 Mandos
- Crear o validar `stick/retroarch/autoconfig/` para **DualSense** y **Switch Pro Controller** en Android 9: nombre del dispositivo y VID/PID tal como los ve RetroArch (*Ajustes → Entrada → Puerto 1*, o `adb shell getevent -il`).
- Primero se actualizan las autoconfiguraciones oficiales. Solo si fallan, se añaden las propias.
- Documentar el emparejamiento en `docs/mandos.md`:
  - DualSense: **PS + Create** hasta que la luz parpadee.
  - Switch Pro: botón de sincronización.

---

## 7. PWA del móvil

### 7.1 Stack
- **Vite + React + TypeScript**
- **vite-plugin-pwa** (manifest, service worker, instalable, pantalla completa)
- Inicio de sesión **con código** (`google.com/device`), con el **mismo cliente OAuth de TV que el stick**: con
  `drive.file` ambos ven los mismos archivos. Google permite CORS en `oauth2.googleapis.com/device/code` y `/token`
  (comprobado). El secreto de ese tipo de cliente no es confidencial y va en la web (variables
  `VITE_GOOGLE_CLIENT_ID` y `VITE_GOOGLE_CLIENT_SECRET`).
- **Drive API v3** por REST (`fetch`, sin `gapi`).
- Estilos: CSS propio con tokens (sección 11), sin librerías de componentes pesadas
- Despliegue: **Vercel** (cuenta del usuario), en la raíz del dominio. La página principal y la política de privacidad
  siguen en GitHub Pages (`site/`) porque están dadas de alta en la pantalla de consentimiento de Google.

### 7.2 Google Cloud (pasos para el usuario, documentar en `docs/google-cloud.md`)
1. console.cloud.google.com → proyecto nuevo "RetroStick".
2. *APIs y servicios → Biblioteca →* activar **Google Drive API**.
3. *Pantalla de consentimiento OAuth →* tipo **Externo**, estado **Pruebas**, añadir el Gmail del usuario como **usuario de prueba**.
4. *Credenciales → Crear ID de cliente OAuth → Aplicación web.* Orígenes JavaScript autorizados:
   - `http://localhost:5173`
   - `https://<usuario>.github.io`
5. Copiar el Client ID a `.env.local` (`VITE_GOOGLE_CLIENT_ID=...`) y como secreto o variable del repo para el workflow de Pages.

### 7.3 Ámbito OAuth: decisión
- **`https://www.googleapis.com/auth/drive.file`** (actualizado 2026-11-03). El flujo de TV del stick no admite el
  ámbito `drive` completo, y `drive.file` es no sensible: sin revisión de Google ni aviso de ámbito restringido.
- Consecuencia: la PWA y el stick solo ven lo que crea RetroStick dentro de `Retro/`. Los juegos se suben desde la PWA
  (o copiándolos al stick).
- ⚠️ VERIFICAR: si un archivo creado con un cliente OAuth es visible para otro cliente del mismo proyecto con
  `drive.file`. Si no, la PWA usará el mismo cliente de TV (flujo de código desde el navegador).
- El token dura unos 60 minutos: renovación silenciosa y, si falla, botón "Volver a iniciar sesión".

### 7.4 Pantallas (ver `docs/maquetas/pwa-movil.png` y `movil.html`)
Barra inferior: **Colección · Buscar · Subir · Partidas · Stick**.

**Colección**
- Cabecera: número de juegos y "sincronizado hace X" (de `status.json`).
- Tarjeta de espacio: tamaño total de `JugandoAhora` frente al espacio libre del stick (de `status.json`; si no existe, 4,5 GB por defecto). Avisar si se supera.
- Filtros: Todos · GB · GBC · GBA · PS1.
- Cuadrícula de 2 columnas: portada, nombre legible e interruptor **"En el stick" / "Solo en Drive"**.
- El interruptor mueve el archivo entre `Coleccion/<c>` y `JugandoAhora/<c>` con `files.update?addParents=&removeParents=`. Actualización optimista con *rollback* si falla.
- PS1 con `.m3u`: mover el `.m3u` **y todos los discos** que referencia como una sola unidad. Lo mismo con `.cue` y sus `.bin`.

**Ficha del juego**
- Portada grande, nombre, consola, región y tamaño.
- Interruptor "En el stick" con texto de estado.
- **Partidas guardadas** de ese juego: buscar en `Partidas/saves` y `Partidas/states` archivos cuyo nombre base coincida con el del juego (`<nombre>.srm`, `<nombre>.state`, `<nombre>.state.auto`, `<nombre>.state1`…).
  - **Descargar:** baja el archivo al móvil.
  - **Restaurar copia anterior:** usa `files.revisions.list` + descarga de la revisión + subida como versión actual. Pedir confirmación y avisar de que el stick debe tener el juego cerrado.
- Borrar juego de la colección: con doble confirmación. **Nunca** borra partidas.

**Buscar juegos**
- Explorador de una colección de archive.org por consola (GB/GBC/GBA/PS1), con portadas. Se escribe el
  **identificador** del elemento (ej. `gba-pal`, la colección PAL de Game Boy Advance) y se listan sus juegos.
- Usa la API pública de archive.org (`metadata/<id>` para localizar el `.zip`/`.7z` y el listado HTML de
  `view_archive.php` para leer los archivos que contiene), todo con CORS habilitado.
- Los nombres de los archivos ya vienen en formato No-Intro/Redump, así que las portadas de
  `libretro-thumbnails` funcionan directamente; hay un filtro por nombre en la propia pantalla.
- **Descarga:** los archivos dentro de un `.zip`/`.7z` se sirven a través de `view_archive.php`, que **sí
  envía cabeceras CORS**, así que el navegador los descarga directamente. Para elementos con archivos sueltos
  (no empaquetados, que archive.org **no** CORS habilita) se usa el proxy `api/download.ts` (Edge Function de
  Vercel, *streaming* sin el límite de 4,5 MB). Cada juego tiene además un enlace "Abrir" que descarga con el
  navegador.
- La identificación, el renombrado No-Intro y la subida reanudable son los mismos que en "Subir copias".
- **Ficha del juego:** al pulsar un juego se abre su ficha con descripción, tráiler embebido y capturas (IGDB,
  sección 7.7), y los botones de subir a Drive y abrir en archive.org.

**Subir copias**
- Selector de archivos múltiple (`.gb .gbc .gba .chd .cue .bin .m3u .pbp`; `.zip` opcional).
- Detección de consola por extensión. Para `.bin`/`.chd`/`.cue` → psx.
- **Identificación del juego (cartuchos):** calcular **CRC32 y SHA-1** en el navegador (Web Crypto para SHA-1, CRC32 propio o librería ligera) y buscarlo en los DAT **No-Intro** de `libretro-database` (`metadat/no-intro/Nintendo - Game Boy*.dat`).
  - `pwa/scripts/build-db.ts` (`npm run build-db`) genera un JSON compacto por consola en `pwa/public/db/` con los
    nombres, `{sha1|crc: nombre}` y el índice de portadas de libretro-thumbnails. **Se guardan en el repo** para que
    la compilación en Vercel no dependa de la red ni de los límites de la API de GitHub; se regeneran a mano.
  - Si no hay coincidencia: búsqueda aproximada por nombre de archivo y, si tampoco, el usuario escribe el nombre a mano.
- **PS1:** identificación por nombre de archivo frente a los DAT de **Redump** (`metadat/redump/Sony - PlayStation.dat`), o por la etiqueta del disco si es fácil. Si no hay coincidencia, nombre manual.
- Muestra "nombre original tachado → nombre No-Intro", chip de consola, chip "✓ Reconocido" o "⚠ Revisar" y barra de progreso.
- **Subida en sesión reanudable** (`uploadType=resumable`). Drive expone `Location` por CORS pero **no `Range`**
  (comprobado), así que el navegador no puede saber cuánto llegó y reanudar por trozos: el archivo va en un solo PUT
  (XHR, con progreso) y, si se corta, se reintenta con una sesión nueva (3 intentos).
- Interruptor **"Enviar también al stick"**: sube directamente a `JugandoAhora/<c>` en vez de a `Coleccion/<c>`.
- Evitar duplicados: si ya existe un archivo con el mismo nombre o SHA-1, preguntar.

**Partidas**
- Lista de todas las partidas (saves y states) ordenadas por fecha, con portada del juego, y las mismas acciones que en la ficha.

**Stick**
- Datos de `status.json`: última sincronización, espacio libre, mando conectado y versión de Retro Ajustes.
- Si `status.json` tiene más de 24 h: aviso "El stick no se ha sincronizado desde…".
- **RetroShop:** escanear el QR de la tele para vincular la tienda del stick.
- **RetroAchievements:** iniciar sesión con usuario y contraseña (`api/ra.ts?login=1` los cambia por el token de
  RetroAchievements; la contraseña no se guarda en ningún sitio) → `Retro/Config/ra.json` `{user, token}`, que el stick
  copia a RetroArch al sincronizar. También para volver a entrar tras cambiar la contraseña, cambiar de cuenta o
  desactivar los logros (borra `ra.json`).
- **Pantallas de inicio:** una fila por consola para subir la BIOS propia del usuario a `Retro/Config/bios` con el
  nombre que espera el emulador; avisa si no es una versión conocida (MD5 de Drive). Ver 8.2d.
- **Cuenta** (administrador): usuarios de la webapp para amigos (`api/_users.ts`, Upstash Redis; contraseñas con
  PBKDF2), que se registran solos con un **código de invitación** que el administrador crea, cambia o cierra. Cada
  uno usa su propio Google Drive. `middleware.ts` no puede importar nada (importar `./api/_users` daba 500 en Vercel).
- **Informes de sticks** (administrador): lo que manda cada stick con Retro Ajustes → Enviar informe (8.2b).

### 7.5 Portadas
```
https://raw.githubusercontent.com/libretro-thumbnails/<Sistema>/master/Named_Boxarts/<Nombre>.png
```
- `<Sistema>`: `Nintendo_-_Game_Boy`, `Nintendo_-_Game_Boy_Color`, `Nintendo_-_Game_Boy_Advance`, `Sony_-_PlayStation`.
- `<Nombre>` = nombre No-Intro/Redump sin extensión, sustituyendo `&*/:\`<>?\|"` por `_` y codificado con `encodeURIComponent`.
- **Preferencia del usuario: portada europea siempre que exista.** Con el índice de `Named_Boxarts` (API de GitHub, `git/trees`, en caché una semana), entre las portadas con el mismo título se elige: europea con el nombre exacto > edición española `(Spain)` > otra europea > nombre exacto > otra región. Se descartan Beta/Proto/Demo/Sample/Kiosk.
- Sin índice (sin red o límite de la API): nombre exacto, sin la parte de idiomas `(En,Fr,De,…)`, `(Europe)`, `(USA, Europe)` y `(USA)`. Si no hay ninguna, tarjeta generada con degradado y título (como en la primera maqueta).
- Caché en el service worker (`CacheFirst`, 30 días).
- **Fuentes** (`pwa/src/lib/thumbs.ts` y `Covers.kt` en el stick): primero el servidor de libretro
  (`thumbnails.libretro.com`) mientras responda; si no (se quedó sin espacio a finales de noviembre de 2026,
  libretro-thumbnails#174), los mismos archivos de su repositorio en GitHub, por wsrv.nl o `rawcdn.githack.com`.
  Se comprueba pidiendo una portada fija (la web al abrirse, el stick cada media hora), así que vuelve a usarse
  solo. En el stick, el último recurso es la portada de IGDB de la ficha.
- **Capturas de cada consola** (`api/igdb.ts`, para las conversiones y los juegos sin capturas en IGDB): la lista
  del servidor de libretro y, si no la da, `public/db/snaps-<consola>.json` (`npm run build-snaps`). Una conversión
  sin capturas propias enseña las de IGDB.

### 7.6 Requisitos técnicos
- Funciona bien con una mano en el móvil. Objetivos táctiles de al menos 44 px.
- Modo offline: muestra la última colección en caché con aviso "sin conexión"; acciones deshabilitadas.
- Capa `drive.ts` con funciones tipadas: `ensureFolders`, `listFolder`, `moveFile`, `uploadResumable`, `download`, `listRevisions`, `restoreRevision`, `readJson`.
- Tests unitarios (Vitest) para: normalización de nombres, URL de portadas, detección de consola, agrupación `.m3u`/`.cue`, emparejamiento juego ↔ partidas.
- Lint + typecheck en CI.

### 7.7 Ficha del juego en "Buscar" (IGDB)
- Al pulsar un juego en la pestaña Buscar se abre su ficha: descripción, **tráiler embebido** y capturas, sacados
  de la API de **IGDB** (Twitch).
- La consulta y el token OAuth se hacen en `pwa/api/igdb.ts` (Edge Function de Vercel), así el `Client Secret`
  de IGDB **nunca** va en el navegador. El cliente llama a `/api/igdb?title=…`.
- **Descripción en inglés** (IGDB no traduce): se muestra `summary` (o `storyline` si no hay). El tráiler es un
  vídeo de YouTube embebido (`videos[0].video_id`); las capturas vienen de `screenshots[]`.

**Configuración (una vez, gratis):**
1. En `dev.twitch.tv/console/apps` → **Registra tu aplicación**. Nombre libre (ej. "RetroStick"), categoría "Otro",
   OAuth redirect URL: `http://localhost` (no se usa).
2. Copia el **Client ID** y el **Client Secret**.
3. En Vercel (proyecto retrostick) → *Settings → Environment Variables* → añadir:
   - `IGDB_CLIENT_ID` = el Client ID
   - `IGDB_CLIENT_SECRET` = el Client Secret
   (sin prefijo `VITE_`: son variables del servidor). Redeploy.
- Sin estas variables, la ficha muestra "IGDB no está configurado" y solo se ve la portada y los botones de subir.
- **Ports:** IGDB junta las versiones de un juego en una sola entrada (Impossible Mission: C64, Master System…). Si
  la versión de la consola pedida salió más de medio año después que la original (`release_dates`), el año es el
  de esa consola y las capturas son las de su propia versión (`Named_Titles` y `Named_Snaps` de libretro-thumbnails,
  buscadas por título en el índice de su servidor), sin el tráiler del original. Si IGDB no tiene capturas, también
  se usan las de libretro. El launcher guarda las fichas con versión (`v`): al subirla, las pide de nuevo una vez.

---

## 8. RetroStick Launcher (Android TV)

### 8.1 Stack
- **Kotlin**, una sola Activity, **Views nativas sin Leanback ni Compose** (lo más ligero para 1 GB de RAM y Mali-450; el diseño es propio).
- Paquete `com.retrostick.launcher`. `minSdk 26` (fuentes como recurso), `targetSdk 28`. Se instala por sideload, así que se puede apuntar a 28 y usar almacenamiento heredado en Android 9.
- `AndroidManifest`: `LEANBACK_LAUNCHER` + `LAUNCHER`; `HOME` + `DEFAULT` en el alias `HomeAlias` (5.5); banner de TV (320×180), `uses-feature android.software.leanback required=false`, `touchscreen required=false`.
- Compilación en local con `./gradlew assembleDebug` (JDK 17). Sin GitHub Actions (descartado, ver fase 4).

### 8.2 Pantalla de inicio (maqueta `docs/maquetas/inicio.html`)
- **Cabecera:** marca, mando conectado (`InputDevice` con `SOURCE_GAMEPAD`), estado de sincronización (hora del último cambio en `/Partidas`, o "sin sincronizar"), Wi-Fi y hora.
- **Pestañas:** «Seguir jugando» (los últimos jugados de todas las consolas; △/Y quita uno) y una por consola con su logo y el número de juegos en `/ROMs/<c>`; cuáles y en qué orden, en Retro Ajustes → Inicio (8.2h). Retro Ajustes se abre con + / Options o con ⚙ arriba. Se cambia con L1/R1. **L2** busca en todos tus juegos (`HomeSearch`).
- Después de los juegos del stick salen los de la colección de Drive («Drive»), que se pasan al stick desde su ficha (`DriveCollection`).
- **Juego seleccionado:** portada grande, nombre (No-Intro sin la parte entre paréntesis), consola y región.
  - *Última partida:* fecha del `.srm`/`.state.auto` en `/Partidas`.
  - *Tiempo jugado:* registro de tiempo de RetroArch (`content_runtime_log`). ⚠️ VERIFICAR la ruta y el formato en la 1.22.2.
  - *Logros:* conseguidos / total en RetroAchievements; «No válida» si la ROM no es una versión que admitan sus
    logros; sin columna en Super Nintendo, en Drive o sin cuenta (ver 8.2c).
  - *Partida guardada:* "✓ Copia en Drive" si todas sus partidas están subidas tal como están en el stick; "Pendiente de subir" si no; "En el stick" sin Drive conectado.
  - Botón **Jugar**: el juego empieza siempre desde el título (`savestate_auto_load = "false"`). Para seguir, □ Detalles (pantalla completa, `DetailsActivity`: Jugar con tres tarjetas con la captura de cada guardado —`savestate_thumbnail_enable`—, progreso, partidas, Lo he terminado, Manual y Borrar) →
    *Donde lo dejaste* (`.state.auto`, se guarda al cerrar) o *Guardado rápido*
    (`.state`, Create+L1 en partida; el launcher lo copia a `.state.auto` y activa la carga automática solo para esa
    partida).
- **Estante** con las portadas de la consola, marca "Jugando" en el último jugado y tarjeta final "+ Añade juegos desde la app del móvil".
- **Ayudas de botones** abajo, con los símbolos del mando que se está usando (por *vendor id*: Sony, Nintendo, Microsoft u otros con el esquema A/B/X/Y de Android):
  PlayStation ✕ Jugar · ○ Atrás · △ Favorito · □ Detalles · L1/R1 · Xbox A/B/Y/X (colores) · LB/RB · Switch A/B/X/Y · L/R (con mando Nintendo, confirmar = botón derecho; ⚠️ VERIFICAR al emparejar el Pro Controller) · sin mando: OK Jugar · ↑ Consolas.
- **Vistas:** carátulas (estante) o lista, con Options o la tarjeta «Vista del inicio». En carátulas, ▲ desde el
  estante lleva a la fila de tráiler y capturas; en la lista, ▶.
- **Lanzar un juego:** intent a `com.retroarch.ra32/com.retroarch.browser.retroactivity.RetroActivityFuture` con `ROM`, `LIBRETRO` y `CONFIGFILE` (verificado, ver `docs/dispositivo.md`).
  Antes, el launcher escribe en `retroarch.cfg` la carga automática (según Continuar…), los atajos (Create + L1 /
  R1 / R2, `docs/mandos.md`), la cuenta de RetroAchievements y un arranque limpio (sin la franja de carga ni los
  avisos de sesión, reasignaciones, configuración o mando), y en los `.opt` de cada núcleo la pantalla de inicio.
- **Portadas:** libretro-thumbnails (misma regla que la PWA, 7.5), con caché en disco y tarjeta de degradado si no hay portada o no hay red.
  Lo que ya está en el stick no espera detrás de las descargas, la portada grande tiene su propio turno, al cambiar
  rápido de pestaña se descartan las peticiones de las que quedan atrás y las de las pestañas de al lado se cargan en
  memoria de antemano (`Covers.kt`).

### 8.2b Pestaña Retro Ajustes
Tarjetas grandes navegables con el mando, en 5 columnas, con los emojis como iconos (decisión del usuario). La
cuarta fila no cabe en la pantalla: la cuadrícula se desplaza para que la tarjeta elegida se vea entera (1.30.2).

| Botón | Acción |
|---|---|
| 🎮 **Emparejar mando** | `com.google.android.intent.action.CONNECT_INPUT` (verificado: `AddAccessoryActivity`). `ACTION_BLUETOOTH_SETTINGS` **no existe** en este stick. |
| 🔄 **Sincronizar ahora** | Conecta Google Drive (código) o lanza la sincronización. |
| 📶 **Wi-Fi** | `Settings.ACTION_WIFI_SETTINGS` |
| ⚙️ **Ajustes de Android** | `Settings.ACTION_SETTINGS` (salida de emergencia si se sustituyó el launcher) |
| 💾 **Espacio** | Lo que ocupa cada consola y los juegos que más liberan (grandes y sin jugar hace tiempo), para quitarlos del stick: la ROM pasa a la colección de Drive y las partidas se quedan (`StorageActivity`). RetroShop lleva aquí si una descarga no cabe |
| 🎛️ **Botones** | Qué hace cada botón en cada consola y cambiarlo (`ButtonsActivity`, 8.2m) |
| 🕹️ **Mandos conectados** | Lista de `InputDevice` con fuente `SOURCE_GAMEPAD` |
| 👾 **RetroArch** | Abre RetroArch (su menú y ajustes) |
| 📱 **Otras apps** | Abre FLauncher |
| ☁️ **Cuenta de Drive** | Muestra el correo conectado y permite desconectar; si el stick baja solo los juegos de `JugandoAhora` o los elige uno a uno (5.3); **Copia del stick** (8.2m) |
| 🛒 **RetroShop** | La tienda (descargar juegos con el mando) |
| ⬆️ **Actualizar launcher** | Ver 8.4 |
| 🔊 **Sonidos** | Volumen de los sonidos del menú |
| 🗂️ **Inicio** | Vista (carátulas o lista), pestañas y pantalla de inicio (8.2h) |
| ✨ **Pantallas de inicio** | Cuántas BIOS hay; activarlas o desactivarlas (8.2d) |
| 🏆 **Mis logros** | Perfil de RetroAchievements (8.2c) |
| 📨 **Enviar informe** | Manda al administrador qué aparato es, versiones, cómo quedó la instalación, BIOS, mandos (y si sus botones se corrigen), espacio, cuentas (sin contraseñas) y los últimos avisos (`Report.kt` → `api/report.ts`, Upstash 30 días). El stick enseña un código; el administrador lo ve en la webapp, Stick → Informes de sticks |

En el inicio: **R2** abre los logros del juego, **▲** desde la estantería sube a la fila de tráiler y capturas.

### 8.2c Logros (RetroAchievements)
- Cuenta: `Retro/Config/ra.json` (desde la app del móvil, 7.4), escrita en `retroarch.cfg` antes de cada partida
  (modo normal, no *hardcore*: el guardado rápido y el avance rápido siguen funcionando). El aviso de logro en
  partida lleva insignia y sonido.
- **R2** en el inicio: los logros del juego al estilo PS5 (progreso, Todos / Conseguidos / Por conseguir, insignia,
  cómo se consigue, puntos, rareza y fecha), traducidos al español (`api/ra.ts`). La ROM se identifica por su hash.
- **Versión no admitida:** si el hash de la ROM no es de una versión que admitan los logros del juego (se encontró
  por el título), la ficha dice «No válida» y el launcher escribe un *override* del juego
  (`RetroArch/config/<núcleo>/<juego>.cfg`, `cheevos_enable = "false"`): sin el aviso «Unsupported Game Version» ni
  logros que fallen. Los logros de aviso de 0 puntos («Unsupported…») no cuentan en las listas.
- **Super Nintendo sin logros:** RetroAchievements no admite Snes9x 2010 (y el S805Y no mueve el Snes9x actual).
- **Mis logros** (Retro Ajustes): avatar, puntos y resumen; *Juegos* (cada juego con logros jugado, con su
  progreso) y *Recientes* (últimos 30 días, agrupados por juego), con L1/R1. ✕ sobre un juego abre su lista de
  logros por su id de RetroAchievements, aunque ya no esté en el stick (`api/ra.ts?profile=1`, `?id=`).

### 8.2d Pantallas de inicio (BIOS del usuario)
- Cada consola muestra su pantalla de arranque con su BIOS: `gb_bios.bin`, `gbc_bios.bin`, `gba_bios.bin`,
  `scph5502.bin` (cualquier BIOS de PS1 conocida, con ese nombre), `bios_E.sms` y `bios_MD.bin`. NES y Super
  Nintendo no tenían.
- Llegan de `Retro/Config/bios` a `RetroArch/system` en cada sincronización (las quitadas de Drive se borran).
- **Solo se usan las versiones conocidas** (MD5 en `Bios.kt` y `pwa/src/lib/bios.ts`): una BIOS de PS1 no reconocida
  dejaba los juegos en negro. Si no hay una conocida, el núcleo arranca como antes (PS1 con su BIOS HLE).
- Opciones que escribe el launcher: `gambatte_gb_bootloader`, `mgba_use_bios` / `mgba_skip_bios`,
  `pcsx_rearmed_bios` (`auto` / `HLE`) y `pcsx_rearmed_show_bios_bootlogo`, `genesis_plus_gx_bios`.

### 8.2e Trucos (launcher 1.26)
- Detalles → **Trucos** (`CheatsActivity`): la lista de trucos del juego con un interruptor cada uno; los habituales
  traducidos (vidas infinitas, invencible…, `Cheats.spanish`) y arriba, el resto en inglés. △ quita todos.
- De dónde salen: `libretro-database/cht/<sistema>/`, los mismos que trae el actualizador de RetroArch. La webapp
  sirve la lista de archivos de cada consola (`pwa/public/db/cheats-<consola>.json`, se regenera con
  `npx tsx scripts/build-cheats.ts`); el stick la guarda una semana, busca los del juego (mismo nombre No-Intro /
  Redump y sus variantes «(Game Genie)», «(Code Breaker)»…; si no hay, los de otra versión del mismo título, con
  aviso, prefiriendo una región que comparta país, p. ej. «Europe» → «Europe, Australia»). Las demos, betas,
  prototipos y revisiones solo valen para ese mismo disco: «Tekken 3 (Europe) (Demo)» es un disco de demos con
  trucos de Tony Hawk's Pro Skater 2 y otros, y salía en Tekken 3 hasta la 1.27.1. Lo que se guardó antes se vuelve
  a buscar (`MATCH_VERSION`). Los baja de GitHub una vez (`files/cheats/<consola>/<juego>.json`). Neo Geo no tiene (FinalBurn Neo usa
  los suyos).
- Los elegidos se guardan por juego (preferencias `cheats`, solo en ese stick). Al abrir el juego, `Cheats.apply`
  escribe `RetroArch/cheats/<núcleo>/<rom>.cht` solo con esos activados (y los códigos maestro de GBA), con
  `cheat_database_path` y `apply_cheats_after_load = "true"`; sin trucos, se borra el archivo.
- **Los logros siguen contando**: RetroArch solo bloquea trucos en modo hardcore y RetroStick usa el normal
  (comprobado en la TV: SMB con «Siempre grande», sesión de RetroAchievements activa).

### 8.2f Novedades (launcher 1.26)
- `News.kt` tiene, por versión, 3–4 líneas de lo que trae. La primera vez que se abre el inicio tras actualizar,
  `NewsActivity` las enseña (nunca en un stick recién instalado). Retro Ajustes → Actualizar launcher las vuelve a
  mostrar cuando ya está al día.
- **Al publicar una versión con algo que contar, añadir su `Release` en `News.RELEASES`.**

### 8.2j Traducciones al español (launcher 1.28)
- Detalles → **Idioma** (`TranslationsActivity`, diseño https://claude.ai/artifact/MonZppVqKizExqBcoxdndv): las
  traducciones de aficionados de archive.org «Compilaciones Traducciones al Español (2024/08)», ROM ya parcheada en
  un zip por traducción. La webapp sirve la lista por consola (`pwa/public/db/trans-<consola>.json`, se regenera con
  `npx tsx scripts/build-translations.ts`); el juego encuentra las suyas por título (`looseKey(displayTitle)`).
  NES, SNES, GB, GBC, Mega Drive y Master System; completas («T+») primero.
- Elegir una baja la ROM traducida a `Traducciones/<consola>/<nombre del juego>.<ext>`: mismo nombre que el
  original, así RetroArch usa las mismas partidas, estados y trucos; la ROM de `ROMs/` y Drive no se tocan.
  `launchInRetroArch` abre `Translations.romFor()` si hay una. «Original» la borra. Los logros solo cuentan en las
  versiones que RetroAchievements conoce (casi nunca las traducciones).

- **En RetroShop** la ficha de un juego sin español dice «Traducción al español disponible» si la hay (nunca en la
  portada: decisión del usuario).

### 8.2k PlayStation en español (launcher 1.29)
- `pwa/scripts/build-psx-es.ts` → `pwa/public/db/psx-es.json` (las listas no cambian; se generan una vez):
  - **Versión española primero:** si un juego está en «[PS1] Recopilatorio de Juegos Localizados al Español», la
    tienda muestra esa versión en lugar de la europea (títulos traducidos emparejados a mano en `src/lib/psx-es.ts`).
    Se baja en **CHD** siempre que el mismo disco exista así: la colección europea de la tienda (421), la de LibCrypt
    `psx-redump-chd-libcrypt` (21, protegidos que en .bin/.cue normal fallarían) o la de traducciones (1); si no, en
    .bin/.cue desde el zip (185, como La Amenaza Fantasma o los Final Fantasy VII–IX). Solo versiones que dicen ser en
    español (Redump: «(Spain)» o «Es»).
  - **Versiones de fans** («PSX - Compilación de Traducciones al Español»), botones aparte de la original:
    «Voces y textos» (fandub), «Solo textos» (o «Descargar traducido» si no hay otra) y «Versión mejorada» (la española
    con los textos corregidos). Sin doblaje latino, hacks ni texturas; nunca el nombre del traductor en pantalla. La línea
    bajo los botones explica el que tiene el cursor; Detalles dice luego «Doblaje de fans», «Traducido por fans» o
    «Mejorado por fans» (`FanVersions`). Se guardan con el nombre de los discos del juego, así el stick ve el mismo juego.
- La webapp solo añade todo esto para el launcher que lo entiende (`/api/shop?extras=1`); también Dragon Ball Z -
  Buu's Fury (USA) en la tienda de Game Boy Advance, desde otra colección (`EXTRAS` en `api/shop.ts`).

### 8.2l RetroShop
- Un juego que ya está en tu Drive y no en el stick sale marcado «En tu Drive» y su ficha ofrece **«Traer de Drive»**
  en lugar de descargar el original (se compara el título; si hay varias copias, el CHD). Las versiones de aficionados
  siguen disponibles.
- Retro Ajustes → RetroShop (`ShopActivity`, `Shop.kt`): el catálogo de una colección de archive.org por consola
  (`DEFAULT_COLLECTIONS` en `pwa/src/lib/recents.ts`), servido por la webapp (`api/shop.ts`, con el pase del stick
  `x-stick-token`, que se consigue vinculando el stick con el QR desde la webapp): sin demos, una versión por título
  (europea primero), discos juntos, con portada, géneros, nota y año de IGDB.
- **Filtros** (fila sobre las portadas): Buscar (teclado propio), Mejor valorados / A–Z / Más nuevos, Género,
  «Para dos» (`pwa/scripts/build-players.ts`), **Duración** (cortos / medios / largos, por el tiempo de historia;
  cada portada lleva abajo a la derecha una pastilla con las horas de historia, cuando se saben) y **↺ Restablecer** (lo devuelve todo a como
  estaba; atenuado si no hay nada que quitar).
- **Ficha:** descripción, idiomas («Traducción al español disponible», 8.2j), tráiler y capturas (la fila se desplaza
  con el cursor), los tiempos de HowLongToBeat en una cápsula («7 h Historia», «Con extras», «Al 100 %» cuando los hay) y los botones.
  Con varias versiones (8.2k), la línea de debajo dice lo que ocupa la que tiene el
  cursor y si es **CHD** o **BIN/CUE**; arriba, el tamaño y el formato del juego. Los juegos de PS1 que llegan en zip
  dicen lo que ocupan sus .bin/.cue (lo que baja el stick y ocupa el juego), no el zip.
- **Descargas:** en cola, con su progreso en la ficha y en la barra de arriba; si se cortan, siguen donde se quedaron.
  **Siguen mientras se juega** (1.30.3): un servicio en primer plano (`KeepAlive.kt`, con su notificación) evita que
  Android cierre RetroStick por memoria al abrir el emulador; lo mismo al pasar un juego de Drive al stick. Al acabar,
  el juego se copia a `JugandoAhora` en Drive. Si no cabe, lleva a Espacio.
- **Duración:** los tiempos salen de HowLongToBeat (`pwa/public/db/time-<consola>.json`, se regenera con
  `npx tsx scripts/build-times.ts` desde el volcado en `pwa/scripts/.hltb/`); el stick la guarda una semana (`Times.kt`)
  y busca por título con el mismo `looseKey` de la webapp (que quita el «The»). Sin dato, no se muestra nada.

### 8.2m Otras pantallas
- **Detalles** (□ en el inicio, `DetailsActivity`): Jugar / Continuar con la captura de cada guardado, tiempo jugado,
  **Duración aproximada** (una regla con los tres tiempos, rellena hasta lo jugado, y «Quedan aprox. 13 horas» de la historia),
  logros, partidas, «Lo he terminado» (🏆, `Finished.kt` → `Partidas/.stick/terminados.json`), Manual (PDF escaneado
  de archive.org, `Manuals.kt` / `ManualActivity`), Trucos (8.2e), Idioma (8.2j) y Borrar.
- **Vista en lista** (`HomeList.kt`): los juegos a la izquierda y la ficha completa a la derecha sobre su captura.
- **Botones** (`ButtonsActivity`): por consola, qué hace cada botón y cambiarlo; se guarda como *remap* de carpeta de
  contenido (`RetroArch/config/remaps/<núcleo>/<consola>.rmp`, jugadores 1–4), encima del del núcleo
  (`stick/retroarch/remaps`). «Restablecer» lo borra. Create / − no se toca: es el botón de los atajos.
- **Segundo mando** = jugador 2 (aviso al conectarlo).
- **Copia del stick** (`Backup.kt`): ajustes del launcher, `retroarch.cfg`, la carpeta `config` (opciones, botones) y
  los perfiles de mando, en un zip a `Retro/Copias` una vez por semana y a demanda; para dejar un stick nuevo o
  reseteado como estaba. Sin juegos, partidas, BIOS ni sesiones.

### 8.2i Teles Android y gráficas modernas (launcher 1.27.1)
- El asistente se ejecuta si falta la configuración de RetroStick (`RetroArch/config/FCEUmm/nes.cfg`), aunque
  RetroArch tenga su propio `retroarch.cfg`: en una Mi TV con Android 10 no se ejecutaba y todo salía en negro.
- Nintendo 64: «RetroStick Núcleos» trae también `mupen64plus_next_gles3`; el launcher lo usa donde la gráfica tiene
  OpenGL ES 3 (`coreFor`, `glesMajor`). La versión GLES2 se cae con GLideN64 en una Mali-G52 (probado 2026-11-14).
- Neo Geo: RetroShop baja la BIOS de la colección de Cylum («BIOS Files/neogeo.zip») con el primer juego si no hay
  ninguna. No trae la AES europea, así que `Bios.neoGeoMode()` pone FinalBurn Neo en `MVS_EUR` (recreativa: crédito
  con Select); con la BIOS del usuario sigue en `AES_EUR`.
- PlayStation (colección restringida) se descarga con la cuenta de archive.org del administrador para cualquier
  usuario de la webapp (`api/download.ts`).

### 8.2h Retro Ajustes → Inicio (launcher 1.27)
- Pantalla completa (`HomeSetupActivity`, diseño A de https://claude.ai/artifact/EhFhiHHwwGfyq7AXRmJ6Kp): a la izquierda
  la vista (Carátulas / Lista) y «Pantalla de inicio» (5.5: enciende o apaga `HomeAlias`); a la derecha una tarjeta por pestaña con
  su logo y sus juegos. [X] la enciende o la apaga; [△]/Y la levanta para moverla con la cruceta ([X] suelta, [O]
  deshace). «Seguir jugando» va siempre la primera. Se guarda al momento (`HomeTabs.kt`: `recentTab`,
  `hiddenConsoles`, `consoleOrder` en las preferencias `home`) y el inicio lo aplica al volver.

### 8.2g Sticks con Android 11 y el botón Home (launcher 1.26)
- Mi TV Stick 4K (Android 11): los mandos llegan con los códigos estándar de Android. Antes de cada juego,
  `PadProfiles.kt` escribe el perfil del Pro Controller para Android 11, aparta los de Android 9 y pone los atajos
  (− + L / R / ZR) con esos códigos (tablas en `docs/mandos.md`). En Android 9 no cambia nada.
- RetroArch usa la frecuencia real de la tele (`video_refresh_rate`, 59,94 Hz en algunas): con 60 se acumulaban
  fotogramas y se notaba retraso.
- **Home durante un juego vuelve al juego** (`RetroArchCmd.kt`): Android se queda con Home (el del Pro Controller en
  Android 11, el del mando a distancia en todos), así que RetroStick, como pantalla de inicio, vuelve a poner
  RetroArch delante y avisa de que el menú está en Captura (Switch) o PS (DualSense). Solo pasa si RetroStick es la
  pantalla de inicio, que desde la 1.30.1 nunca se pide sola: se elige en Retro Ajustes → Inicio (5.5).
  Abrirse solo al encender (`BootReceiver`) solo funciona hasta Android 9 y sigue esa misma casilla.
- **Qué códigos mandan los mandos** no depende de la versión de Android sino del aparato: el launcher pregunta al mando
  si tiene `KEYCODE_BUTTON_C`, que solo da `Generic.kl` (botones en orden HID, como en Android 9); sin él son los
  códigos estándar (`StickStatus.viaGenericKl`, `PadProfiles.standardCodes`). El Mi TV Stick con Android 11 (núcleo
  5.4) manda el DualSense por `Generic.kl`; una tele con Android 10, con los estándar.
- Al entrar a RetroStick (abrirlo o con Home) el cursor está en la pestaña de la consola, no en el juego.
  «Otras apps» abre FLauncher o, si no está, el launcher que haya. No se puede abrir el menú de RetroArch desde fuera:
  su versión de Android no trae órdenes por red, y un servicio de accesibilidad que captura Home rompe la cruceta.

### 8.3 `status.json`
Al abrir la app y periódicamente (WorkManager, cada 60 min), escribir `/storage/emulated/0/Partidas/.stick/status.json`:
```json
{
  "updatedAt": "2026-11-03T18:45:00Z",
  "freeBytes": 3221225472,
  "romsBytes": 1395864371,
  "controllers": ["DualSense Wireless Controller"],
  "appVersion": "1.0.0"
}
```
La sincronización lo sube a `Retro/Partidas/.stick/` y la PWA lo lee. Permiso: `WRITE_EXTERNAL_STORAGE` (Android 9).

### 8.3b Salvapantallas
Tras 5 minutos sin tocar el mando en cualquier pantalla del launcher (Retro Ajustes → Salvapantallas: 5, 10, 15, 20,
30 o desactivado) pasan a pantalla completa las capturas de las fichas de los juegos del stick, los jugados primero,
con zoom lento, el reloj, el nombre, la consola y la última partida. Cualquier botón vuelve donde estabas. No salta
durante un juego, con un diálogo o un tráiler abierto, en el asistente de bienvenida, leyendo un manual ni en el
acceso de RetroAchievements. Si la tele apagaría la pantalla antes, se mantiene encendida hasta que salta; a los 30
minutos de salvapantallas la deja volver a dormirse. Código: `Screensaver.kt`, `ScreensaverActivity.kt`.

### 8.3c Animación al jugar
Al pulsar Jugar, sobre la misma pantalla (que queda detrás, difuminada) sale la consola del juego: entra el cartucho o el disco (con la portada del juego),
se enciende el piloto y suena; en las portátiles la pantalla enseña una captura de la ficha. Dura unos 3 segundos
(4 en las portátiles), OK, A, B o Atrás la saltan y el volumen es el de Retro Ajustes → Sonidos. Mientras, se traen
las partidas de Drive. Se desactiva en Retro Ajustes → Animación al jugar. Código: `LaunchAnimation.kt` y
`assets/launch/launch.html` (los dibujos, en SVG).

### 8.4 Actualizaciones del launcher
Cada stick busca versiones nuevas primero en la versión «stick» de GitHub (`launcher.json` + `launcher.apk`) y, si no,
en Drive (`Retro/Config/launcher`), en cada sincronización; si la hay, pregunta «Actualización del launcher · Instalar /
Ahora no». También desde Retro Ajustes → Actualizar launcher. Android siempre pide confirmar la instalación; la primera
vez hay que permitir a RetroStick instalar apps.

Publicar una versión: subir `versionCode` y `versionName` en `android/app/build.gradle.kts`, añadir su `Release` en
`News.kt` si hay algo que contar, y

**Firma.** El launcher y «RetroStick Núcleos» (también sus APK `debug`, que son los que se publican) se firman con `retrostick-release.jks`,
alias `retrostick`, guardado fuera del repositorio (`C:\Users\<usuario>\tools\`). Android solo instala encima una
actualización firmada con la misma clave: **guarda una copia del `.jks` y su contraseña en Drive** (en privado) y nunca
los subas a git. La ruta y la contraseña van en `android/local.properties` (fuera de git), junto a `sdk.dir` y al
cliente OAuth (`retrostick.clientId`, `retrostick.clientSecret`, ver `docs/google-cloud.md`; sin ellos el APK compila
pero no puede conectar con Drive):

```properties
retrostick.storeFile=C:/Users/<usuario>/tools/retrostick-release.jks
retrostick.storePassword=…
retrostick.keyAlias=retrostick
retrostick.keyPassword=…
```

Sirven también las variables `RETROSTICK_STORE_FILE`, `RETROSTICK_STORE_PASSWORD`, `RETROSTICK_KEY_ALIAS` y
`RETROSTICK_KEY_PASSWORD`.

> **La 1.31.0 cambia de firma** (la clave anterior se perdió): los sticks con una versión anterior tienen que
> desinstalar el launcher e instalarlo de nuevo **una vez**, y volver a configurarlo. Lo mismo «RetroStick Núcleos»
> la próxima vez que se publiquen núcleos.

```sh
cd android && JAVA_HOME=<JDK 17> ./gradlew assembleDebug
node stick/publish-stick.mjs --launcher        # GitHub (todos los sticks)
```

El usuario instala él las actualizaciones desde la tele: se publican, no se instalan por ADB.
`android/publish-update.mjs` (Drive del administrador) usa el cliente OAuth del stick (`local.properties`) y guarda su
token en `android/.publish-token.json` (fuera de git).

---

## 9. Plan de trabajo por fases

### Fase 0 – Repo y base
- [ ] Estructura del repo (sección 10), `.gitignore` (sección 1), licencia y este README.
- [ ] `docs/maquetas/` con las maquetas existentes.
- **Aceptación:** `git status` limpio y ningún binario de juego en el repo.

### Fase 1 – Stick: diagnóstico
- [ ] Conectar por ADB y guardar en `docs/dispositivo.md`: ABI, versión de Android, paquetes instalados, launcher actual, espacio libre y ruta del `retroarch.cfg` (si ya está instalado).
- [ ] Resolver todos los ⚠️ VERIFICAR que dependan del dispositivo.
- **Aceptación:** `docs/dispositivo.md` con los datos reales.

### Fase 2 – Stick: emuladores ✅ (cerrada el 2026-11-03, con pendientes)
- [x] `stick/install.sh` y `install.ps1`.
- [x] Configuración de RetroArch y opciones de núcleo (Gambatte, mGBA).
- [x] Núcleos, información de núcleos y perfiles de mando descargados.
- [x] GBC y GBA a velocidad completa; `.srm`/`.state.auto` en `/Partidas` (ver `docs/dispositivo.md`).
- [ ] **Pendiente:** emparejar DualSense y Pro Controller, validar autoconfig y atajos (Select+Start, guardar/cargar estado, avance rápido).
- [ ] **Pendiente:** PS1 (opciones de PCSX ReARMed y prueba) cuando haya un juego.
- [x] Marcos por consola con tamaño fijo del juego (README 6.4), 2026-11-08.

### Fase 3 – Stick: Google Drive ✅ (cerrada el 2026-11-03)
- [x] Proyecto de Google Cloud y cliente OAuth de TV (`docs/google-cloud.md`). Se usa un proyecto existente, en modo
  *En producción* desde el 2026-11-03 (página principal y política de privacidad en GitHub Pages, `site/`); el stick
  se reconectó después de publicar, así que su conexión ya no caduca cada 7 días.
- [x] Sincronización en el launcher (`Drive.kt`, `DriveSync.kt`, sección 5.3).
- [x] Stick conectado (2026-11-03): primera sincronización con 3 juegos, 4 partidas y `status.json`; la ficha muestra
  "✓ Copia en Drive".
- [x] Quitar/devolver un juego (2026-11-03): mover Oracle of Seasons a `Coleccion/gbc` lo borró del stick; devolverlo
  a `JugandoAhora/gbc` lo volvió a descargar (MD5 idéntico al original). Su partida no se tocó.
- [x] Reposo del stick: se mantiene a los 30 min (`sleep_timeout = 1800000`, decisión del usuario). Dormido no
  sincroniza; al despertar, el launcher vuelve a primer plano y sincroniza enseguida.
- **Aceptación:** al conectar se crea `Retro/` en Drive y suben las partidas y los juegos del stick; un archivo nuevo en
  `Retro/JugandoAhora/<c>` aparece en el menú tras sincronizar; quitarlo de ahí lo borra del stick y su partida sigue en
  Drive; la ficha del juego muestra "✓ Copia en Drive".

### Fase 4 – RetroStick Launcher (APK)
- [x] App Kotlin (sección 8).
- [ ] ~~Workflow de GitHub Actions que publique el APK~~: **descartado** (2026-11-03). El repo es público, el APK
  llevaría el cliente OAuth y se firmaría con otra clave que la del PC. Se compila e instala desde el PC
  (`android/`, `./gradlew assembleDebug`, JDK 17).
- [ ] Fijarla como pantalla de inicio (5.5), con FLauncher como respaldo.
- **Aceptación:** al encender el stick se abre el launcher con el aspecto de la maqueta; los juegos de `/ROMs` aparecen con portada y se lanzan en RetroArch; la pestaña Retro Ajustes funciona con el mando; `status.json` llega a Drive.

### Fase 5 – PWA
- [x] Proyecto Vite + React + TS + PWA, login con código (mismo cliente que el stick) y capa Drive.
- [x] Pantallas Colección, Ficha, Subir, Partidas y Stick.
- [x] Base de datos No-Intro/Redump (`npm run build-db`, guardada en `pwa/public/db/`).
- [x] Despliegue en **Vercel**: <https://retrostick.vercel.app>. **Automático** con cada push a `main` que cambie
  `pwa/` (proyecto conectado al repo, Root Directory `pwa`, `pwa/vercel.json` ignora los demás cambios). Variables
  `VITE_GOOGLE_CLIENT_ID` y `VITE_GOOGLE_CLIENT_SECRET` en el proyecto de Vercel.
- [x] **Acceso con usuario y contraseña** comprobado en el servidor (`pwa/middleware.ts`, Routing Middleware de
  Vercel). Credenciales en variables secretas de Vercel (`AUTH_USER`, `AUTH_PASSWORD`, `AUTH_SECRET`), nunca en el
  repo. Cookie firmada `HttpOnly` de un año; `/__logout` (botón "Cerrar acceso" en la pestaña Stick) la borra.
- [ ] Probar en el móvil (acceso, login de Google, interruptor, subir, partidas, restaurar).
- **Aceptación:** desde el móvil, instalada en la pantalla de inicio: subir un `.gba` con nombre raro lo renombra al nombre No-Intro y muestra portada; el interruptor "En el stick" hace que aparezca o desaparezca en la TV tras sincronizar; las partidas se ven, se descargan y se restaura una revisión anterior.

### Fase 6 – Pulido
- [ ] Revisión de rendimiento en el stick (shaders, overlays).
- [ ] `docs/uso.md`: guía de uso diario para el usuario, en español y sin tecnicismos.

---

## 10. Estructura del repositorio

```
retrostick/
├── README.md
├── .gitignore
├── docs/
│   ├── maquetas/            # inicio.html, movil.html, PNG, img/
│   ├── dispositivo.md       # fase 1
│   ├── google-cloud.md
│   ├── foldersync.md
│   ├── mandos.md
│   ├── bios-ps1.md
│   └── uso.md
├── stick/
│   ├── install.sh
│   ├── install.ps1          # si el PC es Windows
│   ├── config-pack.mjs      # paquete de configuración para sticks nuevos (5.0)
│   ├── publish-stick.mjs    # versión «stick» de GitHub: RetroArch, núcleos, configuración, launcher
│   ├── psx-to-chd.mjs       # PS1 .bin/.cue → CHD (5.6)
│   ├── retroarch/
│   │   ├── retroarch.overrides.cfg
│   │   ├── core-options/
│   │   ├── autoconfig/
│   │   ├── remaps/          # botones de RetroStick por núcleo
│   │   └── overlays/
│   └── apks/                # ignorado por git
├── android/
│   ├── app/                 # RetroStick Launcher (Gradle)
│   └── cores/               # «RetroStick Núcleos» (núcleos como bibliotecas nativas)
├── pwa/
│   ├── src/
│   │   ├── lib/drive.ts
│   │   ├── lib/auth.ts
│   │   ├── lib/romdb.ts
│   │   ├── lib/covers.ts
│   │   ├── screens/
│   │   └── components/
│   ├── scripts/             # build-db, build-igdb, build-players, build-cheats, build-translations, build-psx-es
│   ├── api/download.ts      # proxy Vercel para descargar de archive.org (CORS)
│   ├── api/igdb.ts          # proxy Vercel para IGDB (ficha del juego, 7.7)
│   ├── api/shop.ts          # catálogo de RetroShop (8.2l)
│   ├── api/ra.ts            # RetroAchievements (8.2c)
│   ├── api/report.ts        # informes de los sticks (Enviar informe)
│   ├── public/db/           # generado en build
│   └── vite.config.ts
└── .github/workflows/
    ├── pwa-pages.yml
    └── android-apk.yml
```

---

## 11. Diseño visual

Ver `docs/maquetas/`:
- `inicio-stick.png` / `inicio.html`: menú de la TV (1920×1080).
- `pwa-movil.png` / `movil.html`: PWA (Colección, Ficha, Subir).

**Tokens** (los mismos en la PWA y en Retro Ajustes):
| Token | Valor |
|---|---|
| Fondo | `#0d0b1f` con degradados radiales `#3b2f8f` / `#1d1650` |
| Superficie | `rgba(255,255,255,.05–.07)` |
| Texto | `#f2f0ff` · secundario `#bdb6ec` · terciario `#8f88bd` |
| Acento | `#7c6cff` → `#5b4bd6` |
| OK / sincronizado | `#4ade80` |
| Botón principal | fondo `#fff`, texto `#1b1446` |
| Tipografía | Inter (400/600/700/800) |
| Radios | tarjetas 16 px · paneles 20–24 px · pastillas 20 px |

Tema oscuro únicamente (se usa en TV y de noche). En la TV, el foco se marca con un borde blanco de 3–4 px y sombra de acento.

---

## 12. Problemas conocidos y soluciones

| Problema | Solución |
|---|---|
| RetroArch no instala o no encuentra núcleos | Se ha instalado la versión de 64 bits: usar la de 32 bits (armeabi-v7a). |
| ✕ y ○ cambiados en un juego | Retro Ajustes → Botones de esa consola → «Restablecer». Si pasa en todos los juegos: «Enviar informe» dice si el mando llega por `Generic.kl`; los botones crudos se ven con `adb shell getevent -lt` (8.2g, `docs/mandos.md`). |
| ✕ y ○ cambiados en las pantallas de Android (ajustes, instalar apps) | Android no reconoce el DualSense y usa `Generic.kl` (□ confirma, ✕ es atrás). Sin root no se puede cambiar; RetroStick y los juegos lo corrigen. |
| Una descarga de RetroShop se paraba al empezar a jugar | Android cerraba RetroStick por memoria; arreglado en la 1.30.3 (`KeepAlive`, 8.2l). |
| Parpadeos en juegos de GB/GBA | Activar mezcla de fotogramas o interframe blending. |
| Juego de PS1 no arranca | Probar con la BIOS del usuario en `system/`; revisar `.cue`/`.m3u`. |
| Partida "perdida" | Revisar que `savefile_directory` apunta a `/Partidas/saves`; restaurar una revisión desde la PWA. |
| Conflicto de partidas | No jugar la misma partida en dos dispositivos a la vez; la sincronización se queda con la más reciente. |
| Sin acceso a Ajustes tras cambiar el launcher | `adb shell cmd package set-home-activity me.efesser.flauncher/.MainActivity` (vuelve a FLauncher) o pestaña Retro Ajustes → Ajustes de Android. |
| Stick lento | Cerrar o desinstalar apps preinstaladas no usadas; desactivar animaciones en Opciones de desarrollador. |
| Calentamiento en sesiones largas de PS1 | Alargador HDMI para separar el stick de la TV. |
