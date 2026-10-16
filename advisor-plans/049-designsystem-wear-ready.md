# Plan 049: core:designsystem is Wear OS-ready — wear button presets, 48dp touch floor, no unused module coupling

> **Executor instructions**: Follow this plan step by step. Run every
> verification command and confirm the expected result before moving to the
> next step. If anything in the "STOP conditions" section occurs, stop and
> report — do not improvise. When done, update the status row for this plan
> in `advisor-plans/README.md`.
>
> **Drift check (run first)**:
> `git diff --stat 1bfcfe5b..HEAD -- core/designsystem/build.gradle.kts core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButton.kt advisor-plans/038-wear-os.md`
> On a mismatch with the excerpts below, STOP.

## Status

- **Priority**: P2
- **Effort**: S
- **Risk**: LOW (additive presets; one dependency removal guarded by a full build)
- **Depends on**: 047 (so the wear presets can include the glass variant). Must land **before** plan 038 Stage 2 (the `wearApp/` module).
- **Category**: direction
- **Planned at**: commit `1bfcfe5b`, 2026-10-07

## Why this matters

Plan 038 Stage 2 builds a Compose for Wear OS companion (`wearApp/`). For one
button mechanism to power Windows, Android **and** Wear OS, the watch app must
consume `core:designsystem`'s `DeXButton` instead of growing a third button
stack. Today two things stand in the way: (1) no preset meets Wear's 48dp
minimum touch target with watch-appropriate geometry — the smallest presets
are `DeXCloseButton` sizes of 18–40dp, built for pointer UIs; (2)
`core:designsystem` declares `implementation(project(":core:network"))` and
`implementation(project(":core:data"))` but has **zero imports** from either,
so a watch app would transitively pull the whole network/data stack for no
reason (APK size, battery-relevant init). This plan fixes both and writes the
"Wear uses DeXButton" rule into plan 038.

## Current state

- `core/designsystem/build.gradle.kts` — KMP module, targets `jvm("desktop")` and
  `android { compileSdk = 37; minSdk = 26 }`. commonMain dependencies end with:

  ```kotlin
  implementation(project(":core:network"))
  implementation(project(":core:data"))
  ```

  Evidence of non-use at `1bfcfe5b`:
  `git grep -n -E "com\.dexstudios\.dex\.core\.(network|data)\." -- core/designsystem/src` → **no matches**.
  The lines arrived in commit `331d1285` ("Archive step: promote desktop Compose
  project to repo root"), i.e. a bulk move, not a deliberate dependency.
- Wear OS hardware: `minSdk = 26` is compatible (Wear OS 3+ is API 30+), so the
  module's Android target is consumable by a Wear app as-is.
- `DeXButton` defaults read `androidx.compose.material3.MaterialTheme.colorScheme`
  (mobile Material3). The shared theme is `DeXTheme(darkTheme, content)` in
  `core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/theme/Theme.kt:163`.
  A Wear app therefore wraps DeX components in `DeXTheme` (Wear's own
  `androidx.wear.compose.material3.MaterialTheme` is a separate theme and does not
  feed `DeXButton`).
- `DeXButton` hover lift / hand cursor are no-ops on touch; the spotlight is
  press-driven, so it still renders on a watch. No platform-specific code is needed.
- Preset style exemplar: `DeXButtonDefaults.flatIcon` (DeXButton.kt:239–256) —
  every preset carries a KDoc saying *why* it exists and why its numbers are what they are.

## Commands you will need

| Purpose | Command (cwd `W:\CodeDeX\DeX` unless noted) | Expected |
|---|---|---|
| Desktop compile | `.\gradlew.bat :composeApp:desktopJar --console=plain` | `BUILD SUCCESSFUL` |
| Shared tests | `.\gradlew.bat :core:designsystem:desktopTest --console=plain` | `BUILD SUCCESSFUL` |
| Desktop tests | `.\gradlew.bat :composeApp:desktopTest --console=plain` | `BUILD SUCCESSFUL` |
| Android (cwd `W:\CodeDeX\DeX\DeX`) | `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain` | `BUILD SUCCESSFUL` |

## Suggested executor toolkit

- Before Step 2, read the current Wear OS Material 3 button specs on
  developer.android.com (`androidx.wear.compose:compose-material3` — Button,
  IconButton, EdgeButton). Record the default heights you find in the preset
  KDoc with the source URL. Do not rely on memorised values.

## Scope

**In scope**:
- `core/designsystem/build.gradle.kts` (remove the two unused project deps only)
- `core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButton.kt` (add presets only)
- `core/designsystem/src/commonTest/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButtonStyleTest.kt` (extend — created by plan 047)
- `advisor-plans/038-wear-os.md` (add one Stage 2 rule)
- `advisor-plans/README.md`

**Out of scope**:
- Creating `wearApp/` or adding any `androidx.wear.*` dependency — that is plan 038 Stage 2.
- Changing existing presets or `DeXButton` behaviour.
- Any other dependency in `core/designsystem/build.gradle.kts`.

## Git workflow

- Branch: `advisor/049-designsystem-wear-ready`
- Commits: `build(designsystem): drop unused core:network and core:data dependencies`, `feat(designsystem): add wear button presets`, `docs(plans): require DeXButton in the wear app`.

## Steps

### Step 0: Baseline
Run all four commands; red baseline → STOP.

### Step 1: Remove the unused dependencies
Re-run the evidence grep. If it returns **any** match, STOP. Otherwise delete
the two `implementation(project(":core:network"))` /
`implementation(project(":core:data"))` lines.
**Verify**: all four commands → `BUILD SUCCESSFUL`. If any consumer
(`composeApp`, `DeX/app`) fails because it was relying on these as transitive
deps, STOP and report the failing symbol — do not re-add the lines blindly and
do not add the deps to the consumer without operator approval.

### Step 2: Add wear presets
Add to `DeXButtonDefaults`, each with KDoc citing the spec URL from the toolkit step:

- `wearIcon` — `CircleShape`, `minWidth = minHeight = max(48.dp, <Wear M3 IconButton default>)`, `shadow = DeXButtonShadow.None` (a cast shadow on a black watch face has nothing to land on), `hoverScale = 1f`, `contentGap = 0.dp`.
- `wearAction` — full-width stadium: `CircleShape`, `minHeight = max(48.dp, <Wear M3 Button default height>)`, `fillWidth = true`, `horizontalPadding = 14.dp`, `shadow = DeXButtonShadow.None`, `hoverScale = 1f`.
- `wearGlassIcon` — `glassIcon.copy(minWidth = <wearIcon size>, minHeight = <wearIcon size>)` (requires plan 047).

Use named constants (`private val WearMinTouchTarget = 48.dp`), not repeated literals.
**Verify**: Desktop compile → `BUILD SUCCESSFUL`.

### Step 3: Tests
Extend `DeXButtonStyleTest` with: every `wear*` preset has `minHeight >= 48.dp`
and (`fillWidth` or `minWidth >= 48.dp`); every `wear*` preset has `hoverScale == 1f`.
**Verify**: `:core:designsystem:desktopTest` → green, new tests pass.

### Step 4: Bind plan 038 to the shared button
In `advisor-plans/038-wear-os.md`, add to **Stage 2** scope:

> Every tappable control in `wearApp/` is `DeXButton` (or `DeXCloseButton`) from
> `core:designsystem` using the `wear*` presets, inside `DeXTheme`. Wear Material 3
> is used for screen scaffolding (`AppScaffold`/`ScreenScaffold`, lists, rotary)
> only — no `androidx.wear.compose.material3.Button`/`IconButton` and no hand-built
> clickable buttons. If a Wear-only affordance is needed (e.g. `EdgeButton`
> geometry), add a preset to `DeXButtonDefaults`, not a new component.

Add to 038's STOP conditions: "A Wear control cannot be expressed as a `DeXButton` preset."
**Verify**: `git grep -n "wear\* presets" -- advisor-plans/038-wear-os.md` → 1 match.

### Step 5: Full gates
All four commands → green.

## Test plan

- Extended `DeXButtonStyleTest` (Step 3).
- Build gates prove the dependency removal is safe for both consumers.
- On-watch verification belongs to plan 038 (real hardware required there).

## Done criteria

- [ ] `git grep -n -E "project\(\":core:(network|data)\"\)" -- core/designsystem/build.gradle.kts` → no matches
- [ ] `git grep -n -E "val wear(Icon|Action|GlassIcon)" -- core/designsystem/src` → 3 matches
- [ ] All four commands → `BUILD SUCCESSFUL`
- [ ] 038 contains the Stage 2 rule and the new STOP condition
- [ ] `advisor-plans/README.md` row 049 updated

## STOP conditions

- The evidence grep in Step 1 finds any usage.
- Removing the deps breaks a consumer build.
- Current Wear M3 specs cannot be found or contradict the 48dp floor.
- Plan 047 is not DONE when you reach `wearGlassIcon` — add the other two presets, skip this one, and report.

## Maintenance notes

- If `core:designsystem` ever genuinely needs network/data types, prefer passing plain values in from the app layer; the design system staying dependency-light is what keeps it watch-friendly.
- When `wearApp/` lands, reviewers should grep it for `androidx.wear.compose.material3.Button` and `.clickable(` — both should be absent.
