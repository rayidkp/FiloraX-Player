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
