# Plan 047: DeXButton gains a liquid-glass surface; LiquidGlassIconButton and LiquidGlassButton become DeXButton presets

> **Executor instructions**: Follow this plan step by step. Run every
> verification command and confirm the expected result before moving to the
> next step. If anything in the "STOP conditions" section occurs, stop and
> report — do not improvise. When done, update the status row for this plan
> in `advisor-plans/README.md`.
>
> **Drift check (run first)**:
> `git diff --stat 1bfcfe5b..HEAD -- core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButton.kt core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/glass/LiquidGlassIconButton.kt DeX/app/src/main/java/com/dexstudios/dex/ui/components/DeXButtons.kt`
> If any in-scope file changed since this plan was written, compare the
> "Current state" excerpts against the live code before proceeding; on a
> mismatch, treat it as a STOP condition.

## Status

- **Priority**: P1
- **Effort**: M
- **Risk**: MED (touches the one button every screen uses; glass path is visual)
- **Depends on**: none
- **Category**: tech-debt
- **Planned at**: commit `1bfcfe5b`, 2026-10-07

## Why this matters

`DeXButton` (core:designsystem, commonMain) is documented as "the single button
surface for the app", and Desktop uses it everywhere. But it can only paint an
opaque fill, so every refracting-glass button on Android lives in a second,
parallel stack — `LiquidGlassIconButton` (8 Android call sites, plus it is the
surface inside `DynamicPillButton`, 4 more call sites) and the Android-only
`LiquidGlassButton`. Those buttons get none of DeXButton's centralised layers
(`Role.Button` semantics, hand cursor, hover handling, a single
press-progress definition), and every physics tweak must be made twice.
After this plan, glass is a *style* of `DeXButton`, not a different component,
so one primitive powers every button on Windows, Android and — later — Wear OS.

## Current state

Files:

- `core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButton.kt`
  — the primitive. `DeXButtonStyle` data class (lines 126–145),
  `DeXButtonDefaults` presets (151–304), `DeXButton` composable (346–459).
- `core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/glass/LiquidGlassIconButton.kt`
  — the parallel glass button (lines 60–191).
- `core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/glass/LiquidGlassConfig.kt`
  — `LiquidGlassConfig`, `LiquidGlassPresets`, `LocalBackdrop`, helpers
  `blurRadiusPx`, `refractionScale`, `dynamicHighlight`. Read-only for this plan.
- `DeX/app/src/main/java/com/dexstudios/dex/ui/components/DeXButtons.kt`
  — Android wrappers; `LiquidGlassButton` at lines 114–180 carries the KDoc
  "Refracting liquid-glass button — NOT yet centralised … Migrating it needs a
  backdrop-aware variant on the shared primitive." That variant is this plan.

DeXButton's load-bearing modifier chain (DeXButton.kt:399–439):

```kotlin
Box(
    modifier = Modifier
        .defaultMinSize(minWidth = style.minWidth, minHeight = style.minHeight)
        .then(if (style.fillSurface) Modifier.fillMaxSize() else Modifier)
        .bubbleFluidity(
            config = style.fluidity.copy(enabled = enabled),
            onPressedChanged = { isFluidityPressed = it },
        )
        .shadow(elevation = elevation, shape = style.shape, spotColor = ..., ambientColor = ...)
        .clip(style.shape)
        .background(resolvedContainerColor)
        .then(if (style.border != null) Modifier.border(style.border, style.shape) else Modifier)
        .spotlight(shape = style.shape, config = style.spotlight,
                   enabled = enabled && style.spotlightEnabled, pressProgress = { pressProgress })
        .shinyGlare(shape = style.shape, intensity = if (style.glareEnabled) ... else 0f)
        .hoverable(interactionSource = interactionSource, enabled = enabled)
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .clickable(interactionSource = interactionSource, indication = null,
                   enabled = enabled, role = Role.Button, onClick = onClick),
```

and its press state (DeXButton.kt:358–368):

```kotlin
val isPressed = (isPressedRaw || isFluidityPressed) && enabled
val pressProgress by animateFloatAsState(
    targetValue = if (isPressed) 1f else 0f,
    animationSpec = DynamicMotionConfig.Default.springSpec(isPressed),
    label = "DeXButtonPressProgress",
)
```

LiquidGlassIconButton's glass surface (LiquidGlassIconButton.kt:88–95, 126–163) —
this exact block must move into DeXButton, unchanged in behaviour:

```kotlin
val pressProgress by animateFloatAsState(
    targetValue = if (effectivelyPressed) 1f else 0f,
    animationSpec = spring(
        dampingRatio = if (effectivelyPressed) scalePressDamping else Spring.DampingRatioHighBouncy,
        stiffness = if (effectivelyPressed) scalePressSpeed else scaleSettleSpeed,
    ),
    label = "liquidPress",
)
...
val glassModifier = if (backdrop != null && width >= 1.dp && height >= 1.dp) {
    Modifier
        .size(width, height)
        .then(fluidityModifier)
        .drawBackdrop(
            backdrop = backdrop,
            shape = { config.shape },
            effects = {
                if (config.vibrancyEnabled) vibrancy()
                blur(config.blurRadiusPx(pressProgress, this))
                if (config.lensHeight > 0.dp && config.lensAmount > 0.dp) {
                    val refraction = config.refractionScale(pressProgress)
                    lens(
                        refractionHeight = (config.lensHeight * refraction).toPx(),
                        refractionAmount = (config.lensAmount * refraction).toPx(),
                        depthEffect = config.depthEffect,
                        chromaticAberration = config.chromaticAberration,
                    )
                }
            },
            highlight = { config.dynamicHighlight(pressProgress) },
            shadow = { config.dropShadow },
            innerShadow = { config.innerShadow },
            onDrawSurface = {
                if (config.surfaceTint.isSpecified && config.surfaceTintAlpha > 0f) {
                    drawRect(config.surfaceTint.copy(alpha = config.surfaceTintAlpha))
                }
            },
        )
} else {
    Modifier
        .size(width.coerceAtLeast(0.dp), height.coerceAtLeast(0.dp))
        .then(fluidityModifier)
        .clip(config.shape)
        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.4f))
        .border(1.dp, Color.White.copy(alpha = 0.2f), config.shape)
}
```

Behaviours of LiquidGlassIconButton that callers rely on and that DeXButton
does **not** have today (each must be preserved):

1. **Exact size**, not minimum size: `.size(width, height)`. `DynamicPillButton`
   (DynamicPillButton.kt:447–458) feeds it spring-animated `resolvedWidth` /
   `resolvedHeight` every frame.
2. **Press physics are not gated on `enabled`.** `DynamicPillButton` passes
   `enabled = !isFullyExpanded`, yet the expanded island must still squish
   (`expandedFluidityConfig`) and its optics must still respond to press.
   DeXButton currently does `style.fluidity.copy(enabled = enabled)` and
   `isPressed = (...) && enabled` — applying that to the island would kill its
   expanded-state physics. This is the main regression trap of the plan.
3. **Content is a `BoxScope` filling the surface**, wrapped in
   `transientContentBlur(trigger = contentBlurTrigger ?: effectivelyPressed, config = contentBlur)`.
4. **Glass draws even when disabled** (it is the surface, not decoration).
5. The press spring above (fluidity-driven, `HighBouncy` release) differs from
   DeXButton's `DynamicMotionConfig.Default.springSpec`. Glass mode must use the
   glass spring so the refraction feel does not change.

Conventions: presets live in `DeXButtonDefaults` with a KDoc explaining *why*
the preset exists (see `flatIcon`, DeXButton.kt:239–256 — match that tone).
Data classes are `@Immutable`. Commit style is conventional commits, e.g.
`refactor(designsystem): centralize master pullFactor across desktop and android buttons`.

## Commands you will need

| Purpose | Command (from repo root `W:\CodeDeX\DeX`) | Expected on success |
|---|---|---|
| Desktop compile | `.\gradlew.bat :composeApp:desktopJar --console=plain` | `BUILD SUCCESSFUL` |
| Shared module tests | `.\gradlew.bat :core:designsystem:desktopTest --console=plain` | `BUILD SUCCESSFUL` |
| Desktop tests | `.\gradlew.bat :composeApp:desktopTest --console=plain` | `BUILD SUCCESSFUL` |
| Format check | `.\gradlew.bat spotlessCheck --console=plain` | `BUILD SUCCESSFUL` |
| Android build + tests (run with cwd `W:\CodeDeX\DeX\DeX`) | `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest --console=plain` | `BUILD SUCCESSFUL` |

(These are the exact gates `.github/workflows/validate.yml` runs.)

## Suggested executor toolkit

- Skill `kmp-liquid-glass` (`~/.gemini/config/skills/LiquidGlass/SKILL.md`) —
  read before Step 2; it documents `drawBackdrop` / `rememberLayerBackdrop`
  usage for `io.github.kyant0:backdrop` (version 2.0.1 in `gradle/libs.versions.toml`).

## Scope

**In scope** (the only files you should modify):
- `core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButton.kt`
- `core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/glass/LiquidGlassIconButton.kt`
- `DeX/app/src/main/java/com/dexstudios/dex/ui/components/DeXButtons.kt` (only `LiquidGlassButton`)
- `core/designsystem/build.gradle.kts` (only to add a `commonTest` source-set dependency on `kotlin("test")`)
- `core/designsystem/src/commonTest/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButtonStyleTest.kt` (create)
- `advisor-plans/README.md` (status row)

**Out of scope** (do NOT touch, even though they look related):
- `DynamicPillButton.kt` — it calls `LiquidGlassIconButton`; once that delegates,
  the island inherits the change for free. Editing it doubles the regression surface.
- `LiquidPebble.kt`, `LiquidToggle.kt`, `FluidSegmentedPicker.kt` — these are
  sliders/toggles/segment indicators, not buttons; their springs were tuned
  deliberately (commit `2fa22627`).
- `LiquidGlassConfig.kt` / `LiquidGlassPresets` values — tuning is not part of this plan.
- Any LiquidGlassIconButton call site (Navigation.kt, HistoryScreen.kt) — the
  public signature must stay source-compatible so they compile unchanged.

## Git workflow

- Branch: `advisor/047-dexbutton-glass-surface`
- One commit per step, e.g. `feat(designsystem): add liquid-glass surface mode to DeXButton`.
- Do NOT push or open a PR unless the operator instructed it.

## Steps

### Step 0: Baseline

Run every command in the table. Record pass/fail. If any is already red,
STOP — you cannot attribute later failures.

### Step 1: Extend `DeXButtonStyle` (no behaviour change yet)

Add three fields to `DeXButtonStyle`, each with KDoc in the existing `@param` block:

```kotlin
/** Refracting liquid-glass surface. When non-null and a backdrop is available,
 *  replaces the opaque fill, cast shadow and glare rim with kyant `drawBackdrop`. */
val glass: LiquidGlassConfig? = null,
/** Size the surface exactly to minWidth x minHeight instead of using them as a floor.
 *  Needed by surfaces whose bounds are animated by the caller every frame. */
val exactSize: Boolean = false,
/** Keep press deformation and press-driven optics alive while disabled. A disabled
 *  button normally goes inert; an expanded island is disabled as a button but
 *  must still feel physical. */
val pressPhysicsWhenDisabled: Boolean = false,
```

Add an `indication: Indication? = null` parameter to `DeXButton` (after
`interactionSource`) and pass it to `.clickable(indication = indication)`
instead of the literal `null`. Default is `null`, so existing callers are unchanged.

**Verify**: Desktop compile → `BUILD SUCCESSFUL`.

### Step 2: Implement the glass path inside `DeXButton`

In `DeXButton`:

1. Add parameter `backdrop: Backdrop? = LocalBackdrop.current` (import
   `com.kyant.backdrop.Backdrop` and `LocalBackdrop` from the glass package).
2. Define `val pressGate = enabled || style.pressPhysicsWhenDisabled` and use it
   in place of `enabled` for: `isPressed`, and `style.fluidity.copy(enabled = pressGate)`.
   Hover, cursor, clickable, spotlight and glare stay gated on `enabled`.
3. Choose the press spring:
   - `style.glass == null` → keep `DynamicMotionConfig.Default.springSpec(isPressed)` (unchanged).
   - `style.glass != null` → the glass spring from "Current state" item 5, built
     from `style.fluidity` (`scalePressDamping`, `scalePressSpeed`,
     `Spring.DampingRatioHighBouncy`, `scaleSettleSpeed`).
4. Sizing: replace the `defaultMinSize` line with
   `if (style.exactSize) Modifier.size(style.minWidth.coerceAtLeast(0.dp), style.minHeight.coerceAtLeast(0.dp)) else Modifier.defaultMinSize(...)`.
5. Surface: build `val glassActive = style.glass != null && backdrop != null && style.minWidth >= 1.dp && style.minHeight >= 1.dp` — for non-`exactSize` styles drop the size condition.
   - `glassActive` → replace `.shadow(...)`, `.clip(...)`, `.background(...)` with
     the `drawBackdrop(...)` block from "Current state", using `style.shape` as the
     shape (NOT `config.shape`, so clip/spotlight/backdrop never desynchronise).
     Then `.clip(style.shape)` after `drawBackdrop` so content and spotlight are clipped.
   - `style.glass != null && !glassActive` → the fallback from "Current state":
     `.clip(style.shape).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.4f)).border(1.dp, Color.White.copy(alpha = 0.2f), style.shape)`.
   - `style.glass == null` → existing chain, byte-for-byte unchanged.
   - Glass is drawn regardless of `enabled`.
6. Update the KDoc ordering diagram (DeXButton.kt:315–329) to show the glass branch.

**Verify**: Desktop compile → `BUILD SUCCESSFUL`; then
`git diff -U0 core/designsystem/.../DeXButton.kt` shows the opaque branch's
modifiers unchanged (only wrapped in a conditional).

### Step 3: Add the glass presets

In `DeXButtonDefaults`, add with KDoc:

```kotlin
/** Circular refracting glass icon button: the pill-nav and history toolbar controls.
 *  Glass carries its own highlight and drop shadow, so the glare rim and cast shadow are off. */
val glassIcon = DeXButtonStyle(
    shape = CircleShape,
    minWidth = 56.dp, minHeight = 56.dp,
    shadow = DeXButtonShadow.None,
    glareEnabled = false,
    contentGap = 0.dp,
    glass = LiquidGlassPresets.IconButton,
)

/** Labelled refracting glass call to action, 52dp tall. */
val glassAction = DeXButtonStyle(
    shape = RoundedCornerShape(24.dp),
    minHeight = 52.dp,
    horizontalPadding = 24.dp,
    shadow = DeXButtonShadow.None,
    glareEnabled = false,
    contentGap = 10.dp,
    glass = LiquidGlassPresets.IconButton,
)
```

If `LiquidGlassPresets.IconButton` does not exist under that exact name, STOP.

**Verify**: Desktop compile → `BUILD SUCCESSFUL`.

### Step 4: Make `LiquidGlassIconButton` delegate to `DeXButton`

Keep the public signature **exactly** as today (every parameter, every default).
Replace the body with:

1. Build `resolvedFluidity` exactly as today (lines 97–115).
2. `val style = remember(config, width, height, resolvedFluidity) { DeXButtonDefaults.glassIcon.copy(shape = config.shape, minWidth = width, minHeight = height, exactSize = true, fluidity = resolvedFluidity, glass = config, pressPhysicsWhenDisabled = true) }`
3. Track `effectivelyPressed` for the content blur: collect
   `interactionSource.collectIsPressedAsState()` (the fluidity-press flag is
   internal to DeXButton now; the raw press is sufficient for the blur trigger —
   if visual review in Step 7 shows the blur no longer fires on drag-press, STOP).
4. Call `DeXButton(onClick, modifier, enabled, style, containerColor = Color.Transparent, interactionSource = interactionSource, indication = indication, backdrop = backdrop, overlay = { Box(Modifier.matchParentSize().transientContentBlur(trigger = contentBlurTrigger ?: effectivelyPressed, config = contentBlur), contentAlignment = Alignment.Center, content = content) }) {}`
   — content goes in `overlay` because it is a `BoxScope` that must fill the
   surface; the `RowScope` content lambda is empty.
5. Update the KDoc: "A [DeXButton] with [DeXButtonDefaults.glassIcon]; kept as a
   source-compatible entry point for existing call sites."

**Verify**: Desktop compile, then Android build (cwd `DeX`) → both `BUILD SUCCESSFUL`.
`git grep -n "drawBackdrop" -- core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/glass/LiquidGlassIconButton.kt` → no matches.

### Step 5: Make Android `LiquidGlassButton` delegate

`LiquidGlassButton` currently has **zero call sites** (only an unused import in
`ui/main/components/MediaPickerTray.kt:84`). Keep its signature, replace its body
with `DeXSharedButton(style = DeXButtonDefaults.glassAction.copy(glass = LiquidGlassPresets.IconButton.copy(shape = RoundedCornerShape(24.dp), blurRadius = 14.dp, surfaceTint = MaterialTheme.colorScheme.primary, surfaceTintAlpha = 0.28f, glareFactor = LiquidGlassTokens.GlareFactor * 100f)), backdrop = backdrop, enabled = enabled, onClick = onClick, modifier = modifier, containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))` with the existing icon + text Row content. Replace the "NOT yet centralised" KDoc with one stating it is a glass preset of the shared button. Do **not** delete the function or the unused import — deletion is a user decision (record it under Maintenance notes).

**Verify**: Android build → `BUILD SUCCESSFUL`.

### Step 6: Tests

Create `DeXButtonStyleTest.kt` in `core/designsystem/src/commonTest/...` (add
`commonTest.dependencies { implementation(kotlin("test")) }` to
`core/designsystem/build.gradle.kts` — pattern: `composeApp/build.gradle.kts:107-110`).
Cover pure invariants only (no Compose runtime):

- every preset with `glass != null` has `glareEnabled == false` and `shadow == DeXButtonShadow.None`;
- every preset with `glass == null` has `exactSize == false` and `pressPhysicsWhenDisabled == false` (opaque buttons unchanged);
- `glassIcon.minWidth == 56.dp && glassIcon.minHeight == 56.dp` (matches the old `LiquidGlassIconButton` default).

Enumerate presets explicitly in a list inside the test (no reflection).

**Verify**: `.\gradlew.bat :core:designsystem:desktopTest --console=plain` → `BUILD SUCCESSFUL`, 3 tests pass.

### Step 7: Full gates + visual check

Run every command in the table → all green. Then ask the operator to verify on
an Android device: (a) pill-nav glass buttons refract and squish as before,
(b) the profile `DynamicPillButton` still squishes **while expanded**,
(c) History toolbar glass buttons (cancel / select-all / delete) refract.

## Test plan

- New: `DeXButtonStyleTest` (3 invariant tests, Step 6).
- Regression: all existing gates in the commands table.
- Manual: Step 7 a–c. Visual behaviour cannot be unit-tested here (no Compose UI test harness in `core:designsystem`).

## Done criteria

- [ ] All five commands in the table exit `BUILD SUCCESSFUL`
- [ ] `git grep -n "drawBackdrop" -- core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/glass/LiquidGlassIconButton.kt` → no matches
- [ ] `git grep -n "NOT yet centralised" -- DeX/app` → no matches
- [ ] `git grep -c "drawBackdrop" -- core/designsystem/src/commonMain/kotlin/com/dexstudios/dex/core/designsystem/components/buttons/DeXButton.kt` → 1
- [ ] `git status` shows only in-scope files modified
- [ ] Operator confirmed Step 7 a–c
- [ ] `advisor-plans/README.md` row 047 updated

## STOP conditions

- Code at the cited lines does not match the excerpts.
- `LiquidGlassPresets.IconButton`, `LocalBackdrop`, `blurRadiusPx`, `refractionScale` or `dynamicHighlight` do not exist with the shown signatures.
- Any LiquidGlassIconButton call site needs editing to compile (means the signature drifted).
- The expanded `DynamicPillButton` stops squishing, or content blur stops firing (Step 7).
- A verification fails twice after a reasonable fix attempt.

## Maintenance notes

- `pressPhysicsWhenDisabled` exists solely for the island; if `DynamicPillButton` is ever rebuilt on `DeXButton` directly, keep it.
- Reviewer focus: the opaque branch must be unchanged; the glass shape must be `style.shape`.
- Deferred, needs a user decision: delete `LiquidGlassButton` and the unused `MediaPickerTray.kt:84` import (zero callers at `1bfcfe5b`).
- Deferred: `onLongClick` support on `DeXButton` (see plan 048 maintenance notes).
