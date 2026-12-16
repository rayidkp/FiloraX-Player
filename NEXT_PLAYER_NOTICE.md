# Next Player source attribution

This staged FiloraX controller integration reuses code and vector resources from [Next Player](https://github.com/anilbeesetti/nextplayer), v0.18.0, [commit 70f775318e3d20731617d548b8a1686780c9073a](https://github.com/anilbeesetti/nextplayer/tree/70f775318e3d20731617d548b8a1686780c9073a). Next Player is developed by Anil Kumar Beesetti and the Next Player contributors. Its distribution includes the GNU General Public License, version 3. The copyright and upstream license notices are retained; see LICENSE and app/src/main/assets/licenses/GPL-3.0.txt.

## Source reused

- `feature/player/.../buttons/PlayerButton.kt` → `app/src/main/java/com/example/streamplayer/nextcontroller/PlayerButton.kt`
- `feature/player/.../ui/controls/ControlsTopView.kt`, the bottom action row of `ControlsBottomView.kt`, and `ControlsMiddleView` within `MediaPlayerScreen.kt` → `app/src/main/java/com/example/streamplayer/nextcontroller/ControllerRows.kt`
- Matching vector drawables from `core/ui/src/main/res/drawable` → `app/src/main/res/drawable/next_*.xml` (prefixed resource names; no vector geometry changes)

Modified for FiloraX on 2026-12-16. The port scopes Compose to the controller, changes navigation and state dispatch to call the existing FiloraX Media3 session, adapts touch, safe-area and accessibility handling, and retains the FiloraX configured replay/forward controls, native time row, seekbar, thumbnail preview, configuration controls and gesture layer. The linked upstream source remains available unchanged at the commit above. Compose and AndroidX dependencies retain their respective notices and licenses.

## License and corresponding source

The combined FiloraX program on the GPL controller branch is distributed under GPL-3.0-only, except separately licensed components that retain their notices. For a GitHub Actions build, the workflow run links to its exact source commit. Use that commit and the build files in its tree, not the unmodified upstream Next Player source.

## Before distributing this combined build

Verify that all included FiloraX and third-party components can be distributed under GPL-3.0 terms. Any distributed object code must be accompanied by a GPL-3.0-compliant offer/access path to the exact complete Corresponding Source for the distributed build, including build files and adaptation, as applicable under GPL §6. The upstream URL alone is not Corresponding Source for this combined program. Preserve license and copyright notices in both source and artifact, and do not publish until those checks and user authorization are complete.

## Next Player v0.21.0 integration

Ordinary playback uses Next Player v0.21.0 (Anil Kumar Beesetti and contributors), commit 08845f882dfd3b296342cd2044f96ead9d621faa, specifically feature/player and its eight core modules. Rebuild with `python3 tools/bootstrap-nextplayer.py` to fetch and verify the pinned upstream source archive and apply the integration changes, then use Gradle 9.9.0 with Android API 37.0. The FiloraX application source owns the shell, Settings, storage and request validation. The local MediaStore observer adapts the sharing/debounce pattern from core/media; the private vault stays on the original, separate playback route. Changes made 2026-12-16. Project and embedded license are GPL-3.0. Dependencies retain their separate notices.


The private vault uses Next Player v0.21.0’s video-picker Vault screen and view model, PIN repository and hidden-video index/repository. FiloraX keeps the files under internal no-backup storage and routes playback through its isolated private player rather than the public session. The previous FiloraX Locked Folder uses a separate format and remains accessible without converting its files.

The Local library also uses the pinned upstream VideoItem and FolderItem Composables, the media picker's pull-to-refresh interaction, and the upstream video thumbnail decoder. FiloraX retains its own tabs, library settings and private-file exclusion; private vault thumbnails are excluded from the ordinary thumbnail cache.

The Locked Folder uses the same resolved Material colours as the FiloraX library and main interface, while retaining the Next Player Vault screens, behaviour and protection.

FiloraX also uses the pinned Next Player external-volume scan for manual refresh and reuses its video-list and watch-history confirmation components in the dedicated History tab. The tab keeps FiloraX playback history and does not expose stored stream credentials.
