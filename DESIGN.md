---
name: "Media — Tonal rhythm"
description: "A clear native Android listening archive with confident purple playback and periwinkle controls."
colors:
  primary: "#62367C"
  on-primary: "#FFFFFF"
  primary-container: "#EBE0F5"
  on-primary-container: "#2B1739"
  secondary: "#515B86"
  on-secondary: "#FFFFFF"
  secondary-container: "#D6DEFF"
  on-secondary-container: "#202C55"
  tertiary: "#83502D"
  tertiary-container: "#F2BC92"
  on-tertiary: "#FFFFFF"
  on-tertiary-container: "#311A09"
  surface: "#FAF9FC"
  on-surface: "#21172B"
  surface-variant: "#EAE5F0"
  on-surface-variant: "#62596D"
  surface-container-lowest: "#FFFFFF"
  surface-container-low: "#F4F0F8"
  surface-container: "#EEE8F5"
  surface-container-high: "#E8E0F0"
  surface-container-highest: "#E2D8EB"
  outline: "#7D7288"
  outline-variant: "#D5CBDF"
  dark-primary: "#DDB6F4"
  dark-on-primary: "#3C1C52"
  dark-primary-container: "#53316C"
  dark-on-primary-container: "#F2DFFF"
  dark-secondary: "#BAC5F2"
  dark-on-secondary: "#242E54"
  dark-secondary-container: "#3B466D"
  dark-on-secondary-container: "#DDE3FF"
  dark-tertiary: "#F2BC92"
  dark-tertiary-container: "#653B1D"
  dark-on-tertiary: "#48260F"
  dark-on-tertiary-container: "#FFDCC1"
  dark-surface: "#19141F"
  dark-on-surface: "#F0E7F5"
  dark-surface-variant: "#4B4055"
  dark-on-surface-variant: "#D2C4DB"
  dark-surface-container-lowest: "#130F19"
  dark-surface-container-low: "#221B2C"
  dark-surface-container: "#2A2235"
  dark-surface-container-high: "#352B40"
  dark-surface-container-highest: "#40344C"
  dark-outline: "#A092AB"
  dark-outline-variant: "#4B4055"
  black-surface: "#000000"
  download-saved: "#216C3A"
  on-download-saved: "#FFFFFF"
  dark-download-saved: "#9BD5A5"
  dark-on-download-saved: "#003916"
typography:
  headline-medium:
    fontFamily: "sans-serif"
    fontSize: "28sp"
    fontWeight: 700
    lineHeight: "36sp"
    letterSpacing: "0sp"
  headline-small:
    fontFamily: "sans-serif"
    fontSize: "24sp"
    fontWeight: 700
    lineHeight: "32sp"
    letterSpacing: "0sp"
  title-large:
    fontFamily: "sans-serif"
    fontSize: "22sp"
    fontWeight: 600
    lineHeight: "28sp"
    letterSpacing: "0sp"
  title-medium:
    fontFamily: "sans-serif"
    fontSize: "16sp"
    fontWeight: 600
    lineHeight: "24sp"
    letterSpacing: "0.15sp"
  title-small:
    fontFamily: "sans-serif"
    fontSize: "14sp"
    fontWeight: 600
    lineHeight: "20sp"
    letterSpacing: "0.1sp"
  body-large:
    fontFamily: "sans-serif"
    fontSize: "16sp"
    fontWeight: 400
    lineHeight: "24sp"
    letterSpacing: "0.5sp"
  body-medium:
    fontFamily: "sans-serif"
    fontSize: "14sp"
    fontWeight: 400
    lineHeight: "20sp"
    letterSpacing: "0.25sp"
  body-small:
    fontFamily: "sans-serif"
    fontSize: "12sp"
    fontWeight: 400
    lineHeight: "16sp"
    letterSpacing: "0.4sp"
  label-large:
    fontFamily: "sans-serif"
    fontSize: "14sp"
    fontWeight: 600
    lineHeight: "20sp"
    letterSpacing: "0.1sp"
  label-medium:
    fontFamily: "sans-serif"
    fontSize: "12sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.5sp"
  label-small:
    fontFamily: "sans-serif"
    fontSize: "11sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.5sp"
rounded:
  extra-small: "4dp"
  small: "8dp"
  medium: "16dp"
  episode-row: "12dp"
  large: "16dp"
  extra-large: "24dp"
spacing:
  space-4: "4dp"
  space-8: "8dp"
  space-12: "12dp"
  space-16: "16dp"
  space-20: "20dp"
  space-24: "24dp"
  space-32: "32dp"
components:
  button-primary:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.on-primary}"
    typography: "{typography.label-large}"
  button-tonal:
    backgroundColor: "{colors.secondary-container}"
    textColor: "{colors.on-secondary-container}"
    typography: "{typography.label-large}"
  button-text:
    textColor: "{colors.primary}"
    typography: "{typography.label-large}"
  button-outlined:
    textColor: "{colors.primary}"
    typography: "{typography.label-large}"
  transport-play:
    backgroundColor: "{colors.secondary-container}"
    textColor: "{colors.on-secondary-container}"
    rounded: "{rounded.extra-large}"
    size: "56dp"
  compact-player:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.on-primary}"
    typography: "{typography.title-small}"
    rounded: "{rounded.extra-large}"
    padding: "8dp"
  session-panel:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.on-primary}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.extra-large}"
    padding: "12dp"
  player-utility:
    backgroundColor: "{colors.surface-container-high}"
    textColor: "{colors.on-surface}"
    typography: "{typography.label-medium}"
    rounded: "{rounded.medium}"
    padding: "4dp"
  bookmark-saved:
    backgroundColor: "{colors.tertiary-container}"
    textColor: "{colors.on-tertiary-container}"
    typography: "{typography.label-medium}"
    rounded: "{rounded.medium}"
    padding: "4dp"
  download-saved:
    backgroundColor: "{colors.download-saved}"
    textColor: "{colors.on-download-saved}"
    size: "48dp"
  episode-row:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.on-surface}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.episode-row}"
    padding: "12dp 8dp"
  episode-row-current:
    backgroundColor: "{colors.primary-container}"
    textColor: "{colors.on-surface}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.episode-row}"
    padding: "12dp 8dp"
  episode-row-selected:
    backgroundColor: "{colors.secondary-container}"
    textColor: "{colors.on-surface}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.episode-row}"
    padding: "12dp 8dp"
  episode-row-finished:
    backgroundColor: "{colors.surface-container-low}"
    textColor: "{colors.on-surface-variant}"
    typography: "{typography.title-medium}"
    rounded: "{rounded.episode-row}"
    padding: "12dp 8dp"
  artwork:
    backgroundColor: "{colors.surface-container-high}"
    textColor: "{colors.on-surface-variant}"
    rounded: "{rounded.small}"
  library-tile:
    backgroundColor: "{colors.primary-container}"
    textColor: "{colors.on-primary-container}"
    typography: "{typography.title-small}"
    rounded: "{rounded.large}"
    padding: "16dp"
  library-tile-secondary:
    backgroundColor: "{colors.secondary-container}"
    textColor: "{colors.on-secondary-container}"
    typography: "{typography.title-small}"
    rounded: "{rounded.large}"
    padding: "16dp"
  tag-shortcut:
    backgroundColor: "{colors.secondary}"
    textColor: "{colors.on-secondary}"
    typography: "{typography.title-small}"
    rounded: "{rounded.large}"
  navigation:
    backgroundColor: "{colors.surface-container-low}"
    textColor: "{colors.on-surface-variant}"
    typography: "{typography.label-medium}"
  filter-chip-selected:
    backgroundColor: "{colors.secondary-container}"
    textColor: "{colors.on-secondary-container}"
    typography: "{typography.label-large}"
  search-field:
    backgroundColor: "{colors.surface-container-high}"
    textColor: "{colors.on-surface}"
    typography: "{typography.body-large}"
    rounded: "{rounded.extra-large}"
  popup-card:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.on-surface}"
    rounded: "{rounded.large}"
---
# Design System: Media

## Overview

**Creative North Star: "Tonal rhythm"**

On the Listen screen, the player is easy to pick out even before you read the episode title. Its purple surface holds the cover, title and transport together. In Music and Podcasts, the emphasis shifts to the titles in the list. Each cover keeps its original proportions, so an album sleeve or a podcast illustration remains recognizable at thumbnail size.

**Key Characteristics:**

- A persistent playback surface with a large play/pause control.
- Title-first rows with separate actions for playback, downloads and organization.
- Labeled destinations that stay recognizable as the navigation moves from the bottom edge to a side rail.
- Reading space for notes and lyrics, with playback still within reach.

## Colors

Use the semantic roles from [PodciniTheme](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/AppTheme.kt). The unprefixed tokens describe the fixed light palette. Their `dark-` counterparts describe the fixed dark palette. On Android 12 and later, optional Dynamic Color supplies the Material scheme. With the fixed dark palette, the black option changes the surface to black.

| Treatment | Light surface | Dark surface |
| --- | --- | --- |
| Player panel | Playback purple, `primary` with `onPrimary` | Deep plum, `primaryContainer` with `onPrimaryContainer` |
| Play/pause inside the panel | Pale periwinkle, `secondaryContainer` with `onSecondaryContainer` | `secondary` with `onSecondary` |
| Current episode / selected episode | `primaryContainer` / `secondaryContainer` | Same roles in the dark scheme |
| Saved download | Green check button with white ink | Light green check button with dark green ink |
| Newly saved bookmark | Apricot `tertiaryContainer` with `onTertiaryContainer` | Same roles in the dark scheme |

The player and saved-download helpers choose their foreground and background pairs from the surface luminance. Use those helpers when Dynamic Color is active, too. Body text uses `onSurface`. Source names, durations and supporting text use `onSurfaceVariant`.

**The Explicit State Rule.** Pair the state color with a second cue. The current episode says Playing or Paused, a downloaded item has a check, and batch selection shows a checkbox.

## Typography

Use Android’s scalable sans-serif Material type roles. Headlines are bold, titles are semibold, and the large button label is semibold. Body text retains the Material weights and tracking.

| When the listener is… | Type treatment |
| --- | --- |
| Entering a screen | `headlineSmall` for the app-bar heading. Long titles may wrap to two lines. |
| Scanning a list | `titleMedium` for episode and podcast titles. Set the episode source, time remaining and status in `bodySmall`. |
| Using the player | `titleSmall` for the single-line dock title, `titleMedium` for the large player. The source occupies its own line. |
| Reading details | `titleSmall` in primary for a section label and `bodyLarge` beneath it for notes, descriptions or chapters. |
| Following lyrics | The preview uses medium-weight `titleLarge`. The full reader uses bold `headlineMedium` for timed lyrics and medium-weight `headlineSmall` for untimed text. |
| Operating a control | `labelMedium` for navigation labels, `labelSmall` for dock times, and `labelLarge` for prominent button text. |

**The Title Before Metadata Rule.** Give episode titles the space reclaimed from artwork at large text sizes. Keep source and playback state legible beneath the title.

## Layout

- **Navigation.** Below 600 dp of screen width, Listen, Music, Podcasts and Search appear along the bottom in the listener’s saved order. From 600 dp, the same destinations occupy a 120 dp side rail. Each retains its icon, label and selected indicator.
- **Listen.** The current item scrolls with the queue. On compact layouts, the dock appears once the current item scrolls out of view. At 840 dp of screen width, Listen can show the queue and active player side by side in a 56/44 split.
- **Player and reading pane.** Content is bounded to 960 dp. In a stacked player, controls take up to 52% of the height. With 840 dp of available width the player can sit beside the reading pane. A window at least 600 dp wide and under 600 dp high also uses columns. The queue preview sits below.
- **Library.** The home index is bounded to 840 dp. Category cards use one to three columns with 12 dp gaps. Each column needs 156 dp scaled up with system text size. At 840 dp of available library width, a 220 dp index can stay alongside child views.
- **Lists.** Episode lists use 8 dp side insets and 4 dp between rows. At font scale 1.3, episode artwork shrinks from 72 to 56 dp and titles can use five lines instead of three. Podcast artwork shrinks from 64 to 48 dp, allowing four title lines. Let rows grow with the content.
- **Settings.** Center the scrolling form within 720 dp. At 840 dp of available width, show the 300 dp settings index beside its detail pane. Full-row actions and switches have a 64 dp minimum height. Radio and checkbox rows have a 48 dp minimum.

## Elevation & Depth

The library and queue share a flat reading surface. Changes in tone distinguish the navigation strip, active item and player. Use spacing to group related rows and a thin divider where panes meet. Material sheets and dialogs sit above the list for a choice that needs its own space. The shared popup card uses a 1 dp outline-variant border.

**The Stable Surface Rule.** Keep transport on an opaque panel. Fit the cover inside its own frame so artwork of any brightness leaves the controls readable.

## Shapes

Use the theme’s 8 dp small corners for covers, 16 dp medium or large corners for library tiles, player utility buttons and popup cards, and 24 dp extra-large corners for the player and search field. Episode rows have their own 12 dp clip. The selected navigation icon sits inside a 32 dp-high indicator with 16 dp corners. Its label stays outside the indicator.

## Components

### Navigation and browsing

The selected destination has a primary indicator, an on-primary icon and a primary label. Other destinations use on-surface-variant ink on the low container. Keep all four labels visible in both navigation layouts. [Navigation component](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/ArchiveNavigation.kt)

Music and Podcasts lead with scoped Tags and Playlists shortcuts. Tags uses the stronger secondary fill. Music follows these shortcuts with Tracks, Artists and Albums chips. Library home offers a full-width Tags entrance, then category cards or a flat list. In card view, a 28 dp icon sits beside the title in a row at least 80 dp high. A tag folder row shows its name and media count. In the folder picker, include the parent path so listeners can distinguish identically named folders. [Library screens](app/src/main/kotlin/ac/mdiq/podcini/ui/screens/UnifiedLibraryScreen.kt)

### Search and filters

Use a single-line filled search field with extra-large corners and a high-container background. Once a query is present, the trailing icon clears it. Keep library matches available while online results load. Use removable chips for applied filters and separate controls for scope, sorting and selection. In the filter editor, show common choices first and place additional criteria behind labeled disclosures. [Search screen](app/src/main/kotlin/ac/mdiq/podcini/ui/screens/UnifiedSearchScreen.kt)

### Episode and podcast rows

In a playable episode list, the **row** plays or pauses. The trailing download control has a 48 dp target. Its icon changes from download to a waiting clock, cancel or a saved check. Tapping the check opens download details. Overflow opens the episode’s action sheet. Selection mode replaces the cover with a checkbox and makes a row tap select the item. The selected treatment takes priority over current and finished treatments. Finished episodes use a low-container background, subdued title and desaturated cover. Playback progress runs along the bottom edge, while transfer progress appears under the metadata. [Episode row](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/ArchiveUi.kt)

In podcast search results, the title and fitted cover open the show. A separate outlined Add button starts adding it. A spinner occupies the button while it is busy. A check and an In library label confirm membership. Use the headphones fallback while artwork is missing or loading. [Podcast row and artwork](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/PodcastRows.kt)

### Current-item player

Use the same extra-large rounded panel for all three presentations. The large player has 12 dp inner padding, a multiline title, a seek bar and transport. The dock has 8 dp padding, 40 dp artwork, a single-line title, source and a thin progress line. The collapsed strip keeps the title, time, play/pause and restore action. In the large player, covers are 56 dp on Listen and 80 dp alongside the reading tools.

Play/pause is a 56 dp tonal control. Rewind, forward and next use 48 dp targets. In the large transport group, shuffle and repeat move below the transport when the available width is under 352 dp. Expanding the panel takes 260 ms and collapsing it takes 180 ms with a decelerating size change and short content fade. Respect Android’s animator duration scale. [Shared player](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/CurrentItemPlayer.kt)

Speed, sleep and bookmark are labeled utility buttons at least 56 dp high. Show the saved time after bookmarking and offer Undo for a newly created mark. Present buffering or failure beside the item, with Retry when playback has failed. [Player controls](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/ArchivePlayer.kt)

### Notes and lyrics

Details & notes and Lyrics share a tab strip and a full-width outlined action to open the full view. Omit empty detail sections. Use 4 dp between each section label and value, with 20 dp between sections. In the lyric preview, tapping a line opens the reader. [Reading preview](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/PlayerReadingPreview.kt)

In the full lyric reader, the words occupy a dark field even in the light theme. The current timed line uses full-strength ink and exposes its selected state to accessibility services. With playback available, a tap on a timed line seeks to it. Dragging pauses automatic following. A labeled tonal button resumes it. Leave enough space below the final line for it to reach the same reading position as earlier lines. [Lyrics reader](app/src/main/kotlin/ac/mdiq/podcini/lyrics/LyricsPanel.kt)

### Settings, sheets and feedback

Give the entire settings row one accessible action, including its switch or radio control. Searchable choice dialogs introduce a query field at eight options and cap the choice area at 480 dp. Episode actions use a scrollable modal bottom sheet bounded to 560 dp. Use Listen and Library tabs to separate queue and playback actions from favorites, playlists and tags. File and history actions sit in a disclosure under Library. [Settings rows](app/src/main/kotlin/ac/mdiq/podcini/ui/screens/prefscreens/SettingsComponents.kt) · [Choice dialog](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/ArchiveChoiceDialog.kt) · [Episode action sheet](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/EpisodeActionSheet.kt)

For recent errors, show a long-duration snackbar with a localized title, dismiss control and View action that leads to Notifications. Keep the notice available there after the snackbar disappears. [Error snackbar](app/src/main/kotlin/ac/mdiq/podcini/ui/compose/ErrorSnackbar.kt)

## Do's and Don'ts

### Do

- **Do** use the playback color helpers so foregrounds follow the active theme.
- **Do** keep the row title, the action it performs and its current state understandable with artwork missing.
- **Do** give controls meaningful English and French labels, including icon-only actions.
- **Do** give enlarged text room by shrinking covers, wrapping controls and reducing grid columns.

### Don't

- **Don’t** overlay playback controls on a cover or stretch the cover to fill its frame.
- **Don’t** use the saved-download check for a bookmark. One refers to a file on the device and the other to a position in the recording.
- **Don’t** make an essential action depend on color, motion or a long press alone.
