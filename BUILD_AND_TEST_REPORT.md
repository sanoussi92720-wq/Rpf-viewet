# S18 Car Gallery — Architecture, APK Build Instructions & Test Report

## 1. Modular Architecture
S18 Car Gallery separates asset extraction, binary decoding, 3D rendering, and storage management into independent Kotlin modules:

- **`com.example.rpf`** (`SeekableSource`, `Rpf7Archive`, `ResourceDataReader`, `JenkinsHash`):
  - Random-access SAF `FileChannel` streaming (`SafFileSeekableSource`) so large `dlc.rpf` files (50–500+ MB) are never loaded entirely into RAM.
  - Full RPF7 16-byte header & TOC parsing (`NONE`, `OPEN`, optional `AES-256` with user key, and clear `NG` detection).
  - Recursive directory tree resolution, raw DEFLATE inflation, RSC7 virtual/physical page sizing, `0x50000000`/`0x60000000` pointer translation, and nested `.rpf` (`vehicles.rpf`) streaming.
- **`com.example.ytd`** (`YtdDecoder`, `BcnDecoder`):
  - Parses GTA V PC `TextureDictionary` and `TextureDX11` headers.
  - Pure Kotlin block decompression for `DXT1` (BC1), `DXT3` (BC2), `DXT5` (BC3), `ATI1` (BC4), `ATI2` (BC5), `BC7` (all 8 BPTC modes), and uncompressed `A8R8G8B8`/`X8R8G8B8`/`R8G8B8A8`/`L8`, plus valid `.dds` container generation and automatic mip selection (`<= 1024px`) for mobile memory safety.
- **`com.example.yft`** (`YftDecoder`):
  - Parses GTA V PC RSC7 `FragType` (`v162`) and `GtaDrawable` (`v165`), `ShaderGroup` (including embedded texture dictionaries and shader parameters), `Skeleton`, LOD levels (`0..3` with automatic fallback), `DrawableModel`, `DrawableGeometry`, `VertexBuffer`, `VertexDeclaration`, and `IndexBuffer` (16-bit and 32-bit).
  - Converts GTA V Z-up coordinates to OpenGL Y-up coordinates.
- **`com.example.renderer`** (`VehicleGlRenderer`, `ShowroomShaders`, `ShowroomGlSurfaceView`):
  - OpenGL ES 3.0 automotive showroom renderer with 1024×1024 PCF shadow mapping, studio PBR clearcoat/chrome/rubber/emissive lighting, sorted translucent glass pass, ground-plane turntable, 4 studio backdrops, 1-finger orbit, 2-finger pinch zoom & pan, camera presets (3/4, Front, Rear, Side, Top), fit-to-screen, auto-rotate, and 3D thumbnail capture.
- **`com.example.scanner` & `com.example.data`**:
  - High-speed SAF folder tree traversal via `DocumentsContract`, `VehiclesMetaParser` XML extraction, Room local index/favorites/history caching, DataStore preferences, offline RSC7 caching, and explicit opt-in `OnlineAssetProcessor`.

## 2. APK Build Instructions
1. Open the project in Android Studio (or run via Gradle CLI with JDK 17+ and Android SDK 36).
2. Build a debug APK:
   ```bash
   gradle :app:assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`
3. Build a release APK / App Bundle:
   ```bash
   gradle :app:assembleRelease
   gradle :app:bundleRelease
   ```
4. Run unit and Robolectric tests:
   ```bash
   gradle :app:testDebugUnitTest
   ```

## 3. Verification & Test Report
- **Unit & Robolectric Suite (`:app:testDebugUnitTest`)**:
  - `RagePipelineTest`:
    - Verified end-to-end extraction from an `OPEN` `dlc.rpf` -> nested `vehicles.rpf` -> `s18gt_hi.yft` (`RSC7 v162`) + `s18gt.ytd` (`RSC7 v13`, `DXT1`), validating vertex buffers, index buffers, shader texture references, and RGBA8 texture decompression.
    - Verified 50-package batch `dlc.rpf` scan (`Car01`..`Car50`) skipping corrupted and `NG`-encrypted archives safely without crashing.
    - Verified `BcnDecoder` block decoding (`DXT1`, `DXT5`, `BC7`) and `InvalidMagic` rejection.
  - `ExampleRobolectricTest`:
    - Verified `S18 Car Gallery` application resources and `VehiclesMetaParser` XML extraction on Android SDK 36.
- **Note on Real GTA V Game Files**: No copyrighted Rockstar `.rpf`/`.yft`/`.ytd` assets are bundled in the repository. On device, select any folder containing user-owned GTA V vehicle mod `dlc.rpf` packages via the Storage Access Framework folder picker.
