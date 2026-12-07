# UI / Presentation Layer Blueprint

Android media toolbox app: **PDF, image, video and audio tools**.
Architecture: **MVVM + domain layer** (light Clean Architecture), UI in **Jetpack Compose**.

---

## 1. Overview

- **Total screens:** 14
- **Persistent components:** MiniPlayer bar, global processing sheet
- **Pattern:** every tool screen follows one state machine, so the pattern is built once and reused
- **Rule:** *state* is what the screen **is** (survives rotation); *events* are things that **happen once** (snackbar, navigation, share sheet)

---

## 2. Navigation Structure

Bottom bar with 4 tabs:

```
Tools (Home)  |  Videos  |  Files  |  Settings
```

```
Root NavHost
├── Tools tab
│   ├── Home
│   ├── ImagesToPdf  ─┐
│   ├── PdfToImages   │
│   ├── CompressPdf   ├──> Result (shared)
│   ├── CompressImage │
│   ├── RemoveBg      │
│   └── ExtractAudio ─┘
├── Videos tab
│   ├── VideoLibrary
│   └── Player (full screen, no bottom bar)
├── Files tab
│   └── RecentFiles
└── Settings tab
    ├── Settings
    ├── About / Privacy
    └── Premium (optional)
```

---

## 3. Screen Inventory

| #  | Screen              | Purpose                                                      |
|----|---------------------|--------------------------------------------------------------|
| 1  | **Home**            | Tool cards grouped by category, recent files strip           |
| 2  | **ImagesToPdf**     | Pick, reorder, rotate images; page size and margin options   |
| 3  | **PdfToImages**     | Pick PDF, select pages, format (JPG/PNG) and quality         |
| 4  | **CompressPdf**     | Pick PDF, choose preset, show estimated savings              |
| 5  | **CompressImage**   | Pick image(s), quality/resize, before/after preview          |
| 6  | **RemoveBg**        | Pick image, auto-remove, background options, preview         |
| 7  | **ExtractAudio**    | Pick video, trim range, format, extract                      |
| 8  | **Result** (shared) | Success summary, open/share/save as, size saved              |
| 9  | **VideoLibrary**    | Browse local videos (grid/list, search, sort)                |
| 10 | **Player**          | Full-screen video, gestures, speed, background toggle        |
| 11 | **RecentFiles**     | History of outputs, filter by type, delete                   |
| 12 | **Settings**        | Theme, default quality, output folder, language              |
| 13 | **About / Privacy** | Version, licenses, privacy statement                         |
| 14 | **Premium**         | Paywall (optional, can be postponed)                         |

### Components (not screens)

- **MiniPlayer bar**: shown above the bottom nav while background playback is active
- **Processing dialog/sheet**: progress and cancel, inside each tool (not a separate route)
- **Permission rationale dialog**: notifications and video access
- **Onboarding**: skipped for MVP; use the system SplashScreen API only

---

## 4. Core Pattern: One Screen, One State Machine

Every tool screen (2 to 7) follows:

```
Empty → Selected → Configuring → Processing → Success / Error
```

### Shared building blocks

```kotlin
sealed interface ProcessingState {
    data object Idle : ProcessingState
    data class Running(
        val progress: Float?,        // null = indeterminate
        val currentItem: Int = 1,
        val totalItems: Int = 1
    ) : ProcessingState
    data class Success(val outputs: List<OutputFile>) : ProcessingState
    data class Failed(val error: UiError) : ProcessingState
}

data class OutputFile(
    val uri: Uri, val name: String, val sizeBytes: Long, val mime: String
)

sealed interface UiError {
    data object FileUnreadable : UiError
    data object PasswordProtected : UiError
    data object OutOfMemory : UiError
    data object StorageFull : UiError
    data class Unknown(val message: String?) : UiError
}

// One-off events (not part of state): collected via Channel/SharedFlow
sealed interface UiEvent {
    data class ShowSnackbar(val message: String) : UiEvent
    data class NavigateToResult(val resultId: String) : UiEvent
    data class Share(val uri: Uri) : UiEvent
    data object RequestNotificationPermission : UiEvent
}
```

---

## 5. UiState per Screen

### 5.1 Home

```kotlin
data class HomeUiState(
    val categories: List<ToolCategory> = emptyList(), // Documents, Images, Video & Audio
    val recentFiles: List<RecentFileUi> = emptyList(),
    val isLoading: Boolean = true
)
```

### 5.2 ImagesToPdf

```kotlin
data class ImagesToPdfUiState(
    val images: List<PickedImage> = emptyList(),   // id, uri, rotation, thumbnail
    val options: PdfOptions = PdfOptions(),        // pageSize, orientation, margin, quality
    val selectedImageId: String? = null,           // for rotate/delete actions
    val optionsSheetVisible: Boolean = false,
    val outputName: String = "",
    val processing: ProcessingState = ProcessingState.Idle
) {
    val canCreate get() = images.isNotEmpty() && processing is ProcessingState.Idle
}
```

**Actions:** `AddImages`, `Reorder(from, to)`, `Rotate(id)`, `Remove(id)`, `UpdateOptions`, `Create`, `Cancel`

### 5.3 PdfToImages

```kotlin
data class PdfToImagesUiState(
    val pdf: PickedPdf? = null,                    // uri, name, pageCount, sizeBytes
    val pages: List<PageThumb> = emptyList(),      // lazily rendered thumbnails
    val selectedPages: Set<Int> = emptySet(),
    val format: ImageFormat = ImageFormat.JPG,     // JPG | PNG
    val quality: Int = 90,
    val dpi: Int = 150,
    val passwordRequired: Boolean = false,
    val processing: ProcessingState = ProcessingState.Idle
)
```

**Actions:** `PickPdf`, `TogglePage`, `SelectAll`, `SubmitPassword`, `Export`

### 5.4 CompressPdf

```kotlin
data class CompressPdfUiState(
    val pdf: PickedPdf? = null,
    val preset: CompressionPreset = CompressionPreset.MEDIUM, // LOW | MEDIUM | HIGH (+ CUSTOM later)
    val mode: CompressMode = CompressMode.KEEP_TEXT,          // KEEP_TEXT | MAX_SHRINK (rasterize)
    val estimatedSizeBytes: Long? = null,
    val processing: ProcessingState = ProcessingState.Idle
)
```

### 5.5 CompressImage

```kotlin
data class CompressImageUiState(
    val images: List<PickedImage> = emptyList(),
    val quality: Int = 80,
    val resize: ResizeMode = ResizeMode.None,      // None | Percent(n) | Dimensions(w, h, keepRatio)
    val outputFormat: ImageFormat = ImageFormat.JPG, // JPG | PNG | WEBP
    val targetSizeKb: Int? = null,                 // "under 200 KB" mode
    val previewIndex: Int = 0,
    val originalSizeBytes: Long = 0,
    val estimatedSizeBytes: Long? = null,
    val processing: ProcessingState = ProcessingState.Idle
)
```

> The before/after slider is **local UI state in Compose**, not in the ViewModel.

### 5.6 RemoveBg

```kotlin
data class RemoveBgUiState(
    val source: PickedImage? = null,
    val resultBitmapUri: Uri? = null,              // cutout preview
    val background: BgOption = BgOption.Transparent, // Transparent | Color(c) | Image(uri) | White
    val modelStatus: ModelStatus = ModelStatus.Ready, // Ready | Downloading(p) | Failed
    val processing: ProcessingState = ProcessingState.Idle,
    val exportFormat: ImageFormat = ImageFormat.PNG
)
```

> `ModelStatus` exists because ML Kit may download its model on first use. v2 adds `brushMode` and `undoStack`.

### 5.7 ExtractAudio

```kotlin
data class ExtractAudioUiState(
    val video: PickedVideo? = null,                // uri, name, durationMs, hasAudioTrack
    val trimRange: LongRange = 0L..0L,
    val format: AudioFormat = AudioFormat.M4A,     // MP3/WAV in v1.1
    val bitrateKbps: Int = 192,
    val outputName: String = "",
    val processing: ProcessingState = ProcessingState.Idle
)
```

> Show an error state if `hasAudioTrack == false`.

### 5.8 Result (shared)

```kotlin
data class ResultUiState(
    val outputs: List<OutputFile> = emptyList(),
    val originalSizeBytes: Long? = null,           // for "saved 62%"
    val savedPercent: Int? = null,
    val actions: Set<ResultAction> = setOf(Open, Share, SaveAs, Delete)
)
```

> Reusing one Result screen across all tools removes six separate success screens.

### 5.9 VideoLibrary

```kotlin
data class VideoLibraryUiState(
    val videos: List<VideoItem> = emptyList(),
    val folders: List<VideoFolder> = emptyList(),
    val viewMode: ViewMode = ViewMode.GRID,
    val sort: SortOption = SortOption.DATE_DESC,
    val query: String = "",
    val permission: PermissionState = PermissionState.Unknown, // Granted | Denied | PermanentlyDenied
    val isLoading: Boolean = true
)
```

### 5.10 Player

```kotlin
data class PlayerUiState(
    val currentItem: VideoItem? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0,
    val speed: Float = 1f,
    val controlsVisible: Boolean = true,
    val isLocked: Boolean = false,                 // touch lock
    val isFullscreen: Boolean = true,
    val backgroundPlayEnabled: Boolean = true,
    val playlist: List<VideoItem> = emptyList(),
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val gestureOverlay: GestureHud? = null,        // brightness/volume/seek indicator
    val error: PlayerError? = null
)
```

> This state is **mirrored from `MediaController`**. The ViewModel maps player callbacks into it and never owns the player. The player lives in `PlaybackService`.

### 5.11 RecentFiles

```kotlin
data class RecentFilesUiState(
    val files: List<RecentFileUi> = emptyList(),
    val filter: FileTypeFilter = FileTypeFilter.ALL, // ALL | PDF | IMAGE | AUDIO
    val selection: Set<String> = emptySet(),         // multi-select delete
    val isLoading: Boolean = true
)
```

### 5.12 Settings

```kotlin
data class SettingsUiState(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val defaultImageQuality: Int = 80,
    val defaultPdfPageSize: PageSize = PageSize.A4,
    val saveLocation: SaveLocation = SaveLocation.DEFAULT,
    val backgroundPlayDefault: Boolean = true,
    val isPremium: Boolean = false,
    val appVersion: String = ""
)
```

### 5.13 About / Privacy

Static content: app version, open-source licenses, privacy statement (all processing is on-device).

### 5.14 Premium

State needs `products`, `selectedPlan`, `purchaseState`. Wired to Play Billing later.

---

## 6. Shared UI Components (build first)

| Component                                          | Used by                    |
|----------------------------------------------------|----------------------------|
| `ToolScaffold` (top bar, back, content, bottom action button) | Screens 2 to 7  |
| `FilePickerCard` (empty-state "Select file")       | Screens 2 to 7             |
| `ProcessingSheet` (progress, item count, cancel)   | Screens 2 to 7             |
| `ResultCard` and size-saved badge                  | Result, RecentFiles        |
| `ErrorState` and `EmptyState`                      | Everywhere                 |
| `QualitySlider` / `OptionChips`                    | Tools 2 to 7               |
| `MiniPlayer`                                       | Root scaffold              |
| `PermissionGate` wrapper                           | VideoLibrary, notification prompt |

---

## 7. ViewModel and Composable Conventions

Each ViewModel exposes the same shape:

```kotlin
class XViewModel @Inject constructor(/* use cases */) : ViewModel() {
    val uiState: StateFlow<XUiState>
    fun onAction(action: XAction)
    val events: Flow<UiEvent>   // backed by a Channel
}
```

Each screen is split in two composables:

```kotlin
@Composable
fun XScreen(viewModel: XViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    XContent(state = state, onAction = viewModel::onAction)
}

@Composable
fun XContent(state: XUiState, onAction: (XAction) -> Unit) { /* stateless */ }
```

This makes previews and UI tests easy.

---

## 8. Suggested Build Order

1. Design system: theme, typography, shared components
2. Navigation shell: bottom bar with placeholder screens
3. **Home**, then **CompressImage** (simplest tool; proves the `ProcessingState` pattern)
4. **Result** screen
5. ImagesToPdf, PdfToImages, CompressPdf, RemoveBg
6. VideoLibrary and Player, then `MiniPlayer` once the playback service exists
7. ExtractAudio, RecentFiles, Settings, About, Premium

---

## 9. Next Steps

- [ ] Type-safe navigation routes and bottom bar setup
- [ ] Design system (theme, colors, typography, shared components)
- [ ] First vertical slice: Home → CompressImage → Result
