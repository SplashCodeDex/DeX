# Plan 048: Every Android button is a DeXButton — no Material3 `Button`, no hand-built clickable buttons

> **Executor instructions**: Follow this plan step by step. Run every
> verification command and confirm the expected result before moving to the
> next step. If anything in the "STOP conditions" section occurs, stop and
> report — do not improvise. When done, update the status row for this plan
> in `advisor-plans/README.md`.
>
> **Drift check (run first)**:
> `git diff --stat 1bfcfe5b..HEAD -- DeX/app/src/main/java/com/dexstudios/dex/Navigation.kt DeX/app/src/main/java/com/dexstudios/dex/ui/main/components/MediaPickerTray.kt DeX/app/src/main/java/com/dexstudios/dex/ui/components/island/DynamicIslandPlayground.kt DeX/app/src/main/java/com/dexstudios/dex/ui/components/IslandComponents.kt DeX/app/src/main/java/com/dexstudios/dex/ui/components/island/SelectedItemsCounterPill.kt DeX/app/src/main/java/com/dexstudios/dex/ui/components/DeviceContextMenu.kt DeX/app/src/main/java/com/dexstudios/dex/ui/share/ShareSheetContent.kt`
> Line numbers below are from `1bfcfe5b`. If a file changed, re-locate each
> site by its quoted code; if the quoted code is gone, STOP.

## Status

- **Priority**: P1
- **Effort**: M
- **Risk**: LOW–MED (visual; each site is local)
- **Depends on**: none (independent of 047; can run before or after)
- **Category**: tech-debt
- **Planned at**: commit `1bfcfe5b`, 2026-10-07

## Why this matters

The shared `DeXButton` (core:designsystem) is meant to be the only button
surface, so press squish, shadow ramp, glare rim, spotlight, `Role.Button`
semantics and haptics are tuned in one place. Desktop already conforms (its 4
remaining raw `.clickable` calls are all modal scrims). Android still has
6 Material3 `Button(...)` calls and 7 hand-built buttons
(`Box/Row + clip + background + clickable`) that skip all of that — no
`Role.Button` for TalkBack, no shared press feel, ad-hoc sizes. This plan moves
those onto `DeXButton` presets, so a single tweak now reaches every button.

## Current state

The primitive and its presets —
`core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButton.kt`:

```kotlin
@Composable
fun DeXButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: DeXButtonStyle = DeXButtonDefaults.pill,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    hoverContainerColor: Color = containerColor,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    overlay: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
)
```

Presets used below (all in `DeXButtonDefaults`): `icon` (circle, hoverScale 1.05,
contentGap 0), `action` (circle, minWidth 80, 18/10 padding, focused spotlight),
`dense` (12dp rounded rect, 12/6 padding, Low shadow, gap 6), `listRow`
(12dp rounded, minHeight 48, 16/12 padding, no fill/shadow/glare, `fillWidth`,
gap 16). Vary a preset with `.copy(...)`; never restate a whole style.
**Content must be tinted explicitly** — DeXButton provides no ambient content colour.

On Android, import it as `DeXSharedButton` to avoid clashing with the local
Material-shaped wrapper — exemplar `DeX/app/src/main/java/com/dexstudios/dex/ui/components/DeXButtons.kt:40`:

```kotlin
import com.dexstudios.dex.core.designsystem.components.buttons.DeXButton as DeXSharedButton
```

Exemplar of a 32dp icon button already done right —
`core/.../buttons/DeXCloseButton.kt:176-195`:

```kotlin
val style = remember(size) {
    DeXButtonDefaults.icon.copy(minWidth = size.buttonSize, minHeight = size.buttonSize, fluidity = ...)
}
DeXButton(onClick = { hapticFeedbackType?.let(haptic::performHapticFeedback); onClick() },
          style = style, containerColor = ..., hoverContainerColor = ...) { Icon(...) }
```

### Sites to migrate (A = Material3 Button, B = hand-built button)

| # | File:line | What | Target |
|---|---|---|---|
| A1 | `Navigation.kt:1211` | "Dynamic Experimenting Lab" launcher; `CircleShape`, `surfaceContainer`, 38dp, elevation 6, padding 14/6, icon+text gap 6 | `DeXButtonDefaults.dense.copy(shape = CircleShape, minHeight = 38.dp, horizontalPadding = 14.dp, verticalPadding = 6.dp, shadow = DeXButtonShadow.Raised)`; `containerColor = surfaceContainer`; drop the inner `Row` (DeXButton's content is already a `Row` with `contentGap` 6) |
| A2 | `ui/main/components/MediaPickerTray.kt:310` | "Grant Access"; `RoundedCornerShape(20.dp)`, primary | `DeXButtonDefaults.action.copy(shape = RoundedCornerShape(20.dp))`; `containerColor = primary`; Text tinted `onPrimary` |
| A3–A6 | `ui/components/island/DynamicIslandPlayground.kt:674, 695, 706, 722` | Lab "Exit", "Export Config", "Tweak/Hide Sliders", reset; `CircleShape`, 36dp | one local `val labButtonStyle = remember { DeXButtonDefaults.dense.copy(shape = CircleShape, minHeight = 36.dp) }`; keep each existing container colour and text colour exactly (including `Color(0xFFF1F5F9)`) |
| B1 | `ui/components/IslandComponents.kt:1055-1076` | collapse-chevron, 32dp circle, `White@0.14`, haptic | `DeXButtonDefaults.icon.copy(minWidth = 32.dp, minHeight = 32.dp)`; keep haptic + `onPreviewingIndexChange(null)`; icon 20dp `White` |
| B2 | `ui/components/IslandComponents.kt:1244-1270` | "Pair New Device" pill, `White@0.12`, padding 14/9, gap 8, already `bubbleFluidity()` | `DeXButtonDefaults.dense.copy(shape = CircleShape, horizontalPadding = 14.dp, verticalPadding = 9.dp, contentGap = 8.dp)` — remove the manual `clip/background/bubbleFluidity/clickable/padding` chain |
| B3 | `ui/components/IslandComponents.kt:1281-1300` | per-device "send to" pills, `primary` fill | same style as B2 (hoist one `val` shared by B2/B3), `containerColor = primary` |
| B4 | `ui/components/island/SelectedItemsCounterPill.kt:433-451` | Send, 32dp circle, `contentTint@0.18` | `DeXButtonDefaults.icon.copy(minWidth = 32.dp, minHeight = 32.dp)`; icon 16dp |
| B5 | `ui/main/components/MediaPickerTray.kt:805-821` | play/pause, 32dp circle, fill switches on `isPlaying` | `DeXButtonDefaults.icon.copy(minWidth = 32.dp, minHeight = 32.dp)`; `containerColor` = the existing `if (isPlaying) ...` expression |
| B6 | `ui/components/DeviceContextMenu.kt:230-240` (`DeviceContextMenuItem`) | full-width menu row, 14dp corners, padding 20/14 | `DeXButtonDefaults.listRow.copy(shape = RoundedCornerShape(14.dp), horizontalPadding = 20.dp, verticalPadding = 14.dp, contentGap = 14.dp)`; `containerColor = Color.Transparent`; remove the explicit `Spacer(width 14.dp)` (contentGap replaces it) |
| B7 | `ui/share/ShareSheetContent.kt:146-153` (`OverlayOptInRow`) | full-width row, 16dp corners, `surfaceVariant`, padding 16/12 | `DeXButtonDefaults.listRow.copy(shape = RoundedCornerShape(16.dp), verticalPadding = 12.dp, contentGap = 12.dp)`; `containerColor = surfaceVariant`; remove `Spacer(width 12.dp)`; keep `Column(Modifier.weight(1f))` |

### Explicitly NOT buttons — leave untouched

These raw `.clickable` / `.combinedClickable` calls were reviewed and are not
single-action buttons:

- Scrims / click-swallowers: `Navigation.kt:523, 653`; `ConnectionOptionsDialog.kt:66, 79`; `DeviceContextMenu.kt:77, 91`; `ErrorDialogs.kt:179`; `NavBottomSheet.kt:253, 293`; `HistoryLightbox.kt:44`.
- Cards / list items with long-press or selection: `HistoryScreen.kt:650, 675, 780`; `DeviceCarousel.kt:360, 464`; `DeviceListItem.kt:167, 169`; `MediaPickerTray.kt:512, 563, 627, 739, 869`; `SelectedItemsCounterPill.kt:321, 377`; `ShareSheetContent.kt:185`.
- Thumbnails / inline text targets inside the island: `IslandComponents.kt:129, 1027, 1114, 1141`; `DiscoveryComponents.kt:140`; segment hit area `LiquidGlassSegmentedControl.kt:282`.
- Glass buttons (`LiquidGlassIconButton`, `DynamicPillButton`) — owned by plan 047.

## Commands you will need

| Purpose | Command | Expected |
|---|---|---|
| Android build + tests (cwd `W:\CodeDeX\DeX\DeX`) | `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain` | `BUILD SUCCESSFUL` |
| Format check (cwd `W:\CodeDeX\DeX`) | `.\gradlew.bat spotlessCheck --console=plain` | `BUILD SUCCESSFUL` |

## Scope

**In scope**: the 7 files in the drift-check list, plus `advisor-plans/README.md`.

**Out of scope**:
- `core/designsystem/**` — no new presets; every target above is a `.copy` of an existing one. If a site truly cannot be expressed that way, STOP (do not add a preset ad hoc).
- Every site in "Explicitly NOT buttons".
- Colour values: keep each site's current colours, even hardcoded ones; colour cleanup is separate.
- Removing now-unused imports is in scope only for imports your edit made unused (e.g. `ButtonDefaults`, `PaddingValues`).

## Git workflow

- Branch: `advisor/048-android-button-adoption`
- One commit per file, e.g. `refactor(android): migrate island action pills to DeXButton`.
- Do NOT push or open a PR unless instructed.

## Steps

### Step 0: Baseline
Run both commands; record results. Red baseline → STOP.

### Step 1: A1 (Navigation.kt)
Replace the `Button(...)` at line 1211 per the table. Keep `Modifier.height(38.dp)` out — `minHeight` replaces it.
**Verify**: Android build → `BUILD SUCCESSFUL`; `git grep -n "^\s*Button(" -- DeX/app/src/main/java/com/dexstudios/dex/Navigation.kt` → no matches.

### Step 2: A2 + B5 (MediaPickerTray.kt)
**Verify**: build green; `git grep -n -E "^\s*Button\(" -- DeX/app/src/main/java/com/dexstudios/dex/ui/main/components/MediaPickerTray.kt` → none.

### Step 3: A3–A6 (DynamicIslandPlayground.kt)
**Verify**: build green; no `Button(` matches in that file.

### Step 4: B1–B3 (IslandComponents.kt)
Preserve every haptic call and every callback exactly.
**Verify**: build green; `git grep -n "onPairDevice\|onSendToDevice(device)" -- DeX/app/src/main/java/com/dexstudios/dex/ui/components/IslandComponents.kt` still shows both callbacks, now inside `DeXSharedButton(onClick = ...)`.

### Step 5: B4 (SelectedItemsCounterPill.kt), B6 (DeviceContextMenu.kt), B7 (ShareSheetContent.kt)
**Verify**: build green.

### Step 6: Global check
`git grep -n -E "(^|[^A-Za-z.])(Button|IconButton|TextButton|OutlinedButton|FilledTonalButton|ElevatedButton|FloatingActionButton|FilledIconButton)\(" -- "DeX/app/src/main/*.kt"` → no matches.
Run both commands → green.

### Step 7: Manual check (operator, on device)
Each migrated control: tap fires the same action; squish + spotlight visible on press; TalkBack announces "button". Lab buttons (A3–A6) and the lab launcher (A1) are dev-only — confirm they still open/close the lab.

## Test plan

No unit-testable logic changes (pure UI-surface swaps; callbacks are passed
through unchanged). Gates: Android build + existing unit tests + Step 6 grep +
Step 7 manual pass.

## Done criteria

- [ ] Step 6 grep returns no matches
- [ ] `:app:assembleDebug :app:testDebugUnitTest` and `spotlessCheck` → `BUILD SUCCESSFUL`
- [ ] `git status` shows only in-scope files modified
- [ ] Operator confirmed Step 7
- [ ] `advisor-plans/README.md` row 048 updated

## STOP conditions

- A quoted site no longer matches.
- A site needs a new `DeXButtonDefaults` preset or any `core/designsystem` change.
- A migrated site visibly changes size by more than ~2dp in the manual check (DeXButton uses `defaultMinSize`, so content larger than the old fixed size will grow — report rather than force it).
- A verification fails twice after a reasonable fix attempt.

## Maintenance notes

- New Android buttons: use `DeXSharedButton` with a preset; reviewers should reject new `Button(` or `clip+background+clickable` button chains.
- Deferred follow-up: `DeXButton` has no `onLongClick`, which is why the long-press cards (HistoryScreen, DeviceCarousel, DeviceListItem) stay hand-built. Adding `onLongClick` (via `combinedClickable`) to the primitive would let those cards share the press stack — candidate for a later plan.
- Consider a lint/grep guard in CI for `Button(` under `DeX/app/src/main` once this lands.
