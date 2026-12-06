# SigmaModern Lite

Select **Sigma Lite** on the mode selection screen: it is the card under SigmaModern's. The mode is saved as `SIGMA_LITE`. Like every presentation, it shares the module registry, the settings and the saved config with the others. Only the look changes.

Lite is the white, quiet branch of SigmaModern. It shares no visual code with SigmaModern: no `ModernStyle`, `ModernTypography`, `ModernScene` or `ModernSkin`. Every surface SigmaModern draws checks `== SIGMA_MODERN` and stays off. The design starts from two places:

- **The old Jello's restraint**: white, Helvetica Neue, nothing heavy.
- **iOS 26's vocabulary**:
  - frosted light glass with a specular rim;
  - continuous ("squircle") corners;
  - inset grouped lists, capsule controls, a floating tab bar with a sliding lens;
  - spring motion.

All of it lives in `com.mentalfrostbyte.jello.gui.lite`.

## Foundation

- **`Lite`** holds what every surface agrees on:
  - The palette: label inks `INK`…`INK_4`, separators, and the iOS system colours.
  - One colour per module category, the way the Settings app tints its rows: Combat red, Movement blue, Player green, Item orange, World cyan, Render purple, Interface indigo, Exploit pink, Misc grey.
  - The group alpha (`Lite.fade(a)`, nested scopes multiply). Every Lite primitive honours it, so a whole card fades by wrapping it.
  - The motion helpers: `approach`, `easeOut`, `springOut` (an underdamped spring for sheets and docks) and `Spring` (a damped spring that follows a moving target, such as the tab lens or the hotbar lens).
- **`LiteShapes`** draws everything as cached nine-slice masks, painted once by Skia at the GUI scale's density and tinted by the blit colour:
  - Fills, rings, the banded rim (bright top, dim sides) and gradients.
  - Gaussian shadows: a shape too small for its corners gets an exact-size mask from a small LRU, so a capsule's shadow is never squeezed.
  - Soft colour blobs for the wallpaper.
  - Corners are superellipses (exponent 4.6, reaching 1.28× the radius), so they read as continuous rather than circular. A radius of at least half the short side gives a true capsule.
- **`LiteText`** draws Helvetica Neue Medium/Light (body) and SF UI Display Bold (titles) through `LegacyFonts`. It reads the faces' real metrics, so `y` is the cap top and `middle` centres the cap height on a line.
- **`LiteIcons`** are SF-Symbols-like glyphs on a 24-unit grid: one per category, plus the UI's own (search, chevrons, check, reset, gear, power…). They are painted by Skia and cached per pixel size.
- **`LiteGlass`** has five recipes:
  - `sheet`: a window;
  - `bar`: the dock, a tab bar or a capsule button;
  - `lens`: the white selection pill;
  - `hud`: world-blurred glass through the `sigma$blurRounded` hook;
  - `group`: a plain white inset card.
- **`LiteControls`** has the controls: the 26×15 green switch, the slider with an optional tick row, the segmented control with a sliding thumb, the colour well and the key chip.
- **`LiteWallpaper`**: a pale cool gradient with five drifting pastel blobs and a white veil. It is painted live, with parallax, and has no bitmap.

## Main menu

`LiteMainMenuScreen` (`MainMenuRouter`, `SIGMA_LITE`) is laid out like a lock screen:

- **Top**: a status bar with the Σ mark and "Sigma **Lite**". At the top right, an account capsule opens the account manager.
- **Centre**: the date, a large SF Bold clock and a greeting in the game's language (English or Chinese).
- **Bottom**: a glass dock of app icons, gradient squircles with white glyphs:
  - Singleplayer, Multiplayer, Settings, Accounts and Modes;
  - after a divider, Quit.
  - Icons swell under the pointer, macOS-style, on springs. A label bubble names the hovered (or keyboard-focused) icon. Multiplayer explains itself when it is unavailable.
- **Motion**: everything rises in on springs when the menu opens. Leaving fades the menu to white. `LiteTransitions` then fades the next screen (a vanilla one included) up out of the same white. It is drawn from a marked hook in `Gui`.

## ClickGUI

`LiteClickGuiScreen` is a single frosted sheet, laid out like the iOS Settings app.

- **Header**: a large title names the category, with "N of M on" under it. A search field sits at the top right. Typing anywhere, `/` or Ctrl+F starts a search. Esc clears it, and results are grouped by category under coloured headers.
- **Modules**: an inset grouped list. Each row shows:
  - the name and a line of description;
  - the key chip when bound;
  - a green switch;
  - a chevron for modules with settings.
  - Left-click switches the module. Right-click or the chevron opens it. Middle-click binds it: a key, a side mouse button, or Backspace to clear.
- **A module's page** pushes in from the right, with a blue "‹ Category" back button.
  - Its first group holds Enabled, Keybind (click to bind, right-click to clear) and Bind Mode (a Toggle/Hold segmented control).
  - Under "SETTINGS", each setting gets the iOS control for it:
    - booleans: switches;
    - numbers: a value and a slider (scroll to step, click the value to type one);
    - choices: a segmented control when four or fewer fit, otherwise a pop-up button that opens a glass menu with a check mark;
    - colours: a colour well that opens a swatch popover, and an editable hex value;
    - text: a field;
    - shortcuts: a key chip.
    - Item lists and slot layouts open their editors, as everywhere else.
  - A reset arrow appears on hover when a setting differs from its default.
- **Tab bar**: the categories sit in a floating glass tab bar along the bottom. A lens slides on springs to the chosen tab, which widens to show its name. Hovering another tab names it in a bubble, and ←/→ step through the tabs.
- **Motion**: the sheet opens with a spring (scale 0.94→1 and fade) and closes with a short fade through `SigmaClickGui.beginClose`. Rows dissolve under the header and behind the tab bar, with a scroll indicator that fades out.
- **Input state**: key capture, text editing and slider drags come from the shared `ClickGuiInteractions`. Two helpers were added for Lite:
  - `cancelModuleBind`: a plain left/right click cancels a pending bind instead of binding the button.
  - `commitEditing`: a click elsewhere keeps what was typed, as a tap outside a field does.

`LiteModules` decides what is listed: every shared module (`ModuleStyleFilter.SHARED`), plus the three presentation-supplied ones Lite's HUD draws (Keyboard, TargetHUD, PotionStatus). Jello's and SigmaModern's own widgets would do nothing in Lite, so they are left out, from the ArrayList too.

## In-game HUD

`LiteHud` draws from marked hooks in `Hud`. The modules keep the policy and Lite does the drawing:

- **Wordmark** (top left): a glass capsule with the Σ mark, "Sigma Lite" and the time.
- **TabGUI** (`TabGui`, shared): two glass lists with category tiles. A white lens slides over the selection, and the module list shows a green dot for modules that are on. It lays out every category with `ModuleStyleFilter.SHARED`. Its Background setting sets how frosted it is, and Keybinds shows keys.
- **Keyboard**: glass keycaps, W A S D and, optionally, LMB/RMB with CPS. A pressed key frosts over, shrinks a little and turns blue. Scale and Background apply.
- **ArrayList**: one world-blurred glass capsule per module that is on, with a dot in its category's colour before the name and the mode in light text when Suffix is on.
  - Lines slide in and out and ease into place while Animations is on.
  - Honoured: Position, Sort, Suffix, Hide Visuals, Font Size, Spacing, Background (how frosted; Lite always draws the capsule), Blur and Blur Strength.
  - Not used: Colour, Colour Mode, Bloom, Accent Bar and the Jello/Classic-only settings. Lite colours by category.
- **PotionStatus**: effect capsules with the vanilla effect sprite on a tile in the effect's colour, the name with its level, the time left and a duration bar. Vanilla's icons give way to them.
  - They stand bottom-right, above the hotbar line. When the ArrayList is in the bottom-right corner, they move to the top right.
  - Honoured: Sort, Show Level, Show Time, Duration Bar, Background, Blink Expiring and Hide Ambient.
- **TargetHUD**: a glass card beside the crosshair with:
  - the face (players) or a person glyph;
  - the name, health and distance;
  - a capsule health bar (green, orange, red) with absorption in yellow. The bar eases to its new value.
  - Both modes use this fixed place. Scale and Background apply.
- **Toggle banner**: when a module is switched during play (by its key or the TabGUI), a banner drops from the top centre like an iOS notification, with the category tile, the name and an On/Off pill. It is registered on the event bus for the whole run (`LiteHud.ToggleBanner`, `Client`).
- **Hotbar**: a clear glass capsule. A white lens slides on a spring to the chosen slot and stretches a little while it travels. The off-hand slot gets the same glass. Items stay at vanilla's coordinates.
- **F3**: the left stack hides while F3's text is up, and the right-hand list starts below F3's right column.

## Vanilla screens

`LiteSkin` is Lite's counterpart of `ModernSkin`, called from the same marked hooks in `AbstractButton`, `AbstractSliderButton`, `EditBox`, `Checkbox`, `AbstractSelectionList`, `AbstractScrollArea`, `MenuTabBar` and `Screen`, plus `CreateWorldScreen`'s header and footer.

Vanilla keeps its layout, its font and its white labels. White text can't sit on white glass, so Lite does what iOS does behind a sheet: the wallpaper (or the world) is blurred and dimmed under a cool veil, and the controls are clear glass capsules with a bright rim over it:

- **Buttons**: capsules.
- **Sliders**: a capsule track with a slim white handle.
- **Fields**: smoked, with a blue focus ring.
- **Checkboxes**: filled blue with a check when selected.
- **Lists**: a soft white selection band.
- **Tabs**: a glass capsule, with no underline.
- **Scrollbars**: a slim white thumb.

## Mode card

`LiteModeCard` is drawn by `ModeSelectScreen` under the SigmaModern card. It shows a strip of the live wallpaper with the Σ mark, the wordmark and four dock icons. It lifts on hover, and a blue ring marks it as the current mode.

## Verification

Run these as in `env-agent.md`, with `CLIENT_MODE=SIGMA_LITE`:

```bash
CLIENT_MODE=SIGMA_LITE scripts/capture.sh menu.png 200
CLIENT_MODE=SIGMA_LITE scripts/capture.sh gui.png 240 -Dsigma.debug.openGui=SIGMA_LITE
CLIENT_MODE=SIGMA_LITE scripts/capture.sh page.png 240 -Dsigma.debug.openGui=SIGMA_LITE -Dsigma.debug.modernPreviewView=DETAIL:KillAura
CLIENT_MODE=SIGMA_LITE scripts/capture.sh search.png 240 -Dsigma.debug.openGui=SIGMA_LITE -Dsigma.debug.modernPreviewView=SEARCH:auto
CLIENT_MODE=SIGMA_LITE scripts/capture.sh options.png 240 -Dsigma.debug.openScreen=OPTIONS
```

`modernPreviewView` takes `CATEGORY:<category>`, `DETAIL:<module>` or `SEARCH:<text>` for Lite's ClickGUI.

For the HUD:

1. Join the local server with `CLIENT_MODE=SIGMA_LITE SERVER=127.0.0.1:25565 scripts/game.sh start -Dsigma.debug.enableModules=ArrayList,TabGUI,Keyboard,PotionStatus,TargetHUD,KillAura`.
2. Set up the state:
   - give effects with `server.sh cmd`;
   - summon an invulnerable husk in front of the player for the target card;
   - step the TabGUI with `game.sh key Right`/`Down`/`Return` to see the toggle banner.
3. Take a screenshot.

Tests: `LiteMotionTest` (spring, approach, nested fades, colour helpers), `LiteModulesTest` (what Lite lists) and `ClickGuiInteractionsTest` (the two helpers above).
