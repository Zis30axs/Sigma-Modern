# SigmaModern Lite

Select **Sigma Lite** on the mode selection screen: it is the right half of the wide bottom card, across the diagonal from SigmaModern. The mode is saved as `SIGMA_LITE`. Like every presentation, it shares the module registry, the settings and the saved config with the others. Only the look changes.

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

## Entering a world

When you enter a singleplayer world, join a server or change dimensions, Modern's `WorldTransition` sends a ripple across the ground as the scene fades in over 450 ms. Turning off **Animations** skips the effect in Lite. Teleports and respawns within the same dimension do not trigger it.

Lite keeps the loading progress visible on login. During a dimension change, the destination stays dark until the terrain is ready. If the section underfoot renders later than the camera section, Lite waits up to 1.5 seconds for it. The animation starts after the first frame of the reveal so shader compilation won't use up the fade.

## ClickGUI

`LiteClickGuiScreen` is one glass window: a sidebar on the left and a page beside it. It is drawn immediately: each frame lays everything out from the live model and records the clickable rectangles (`hit`), scroll areas (`scroll`) and wheel targets as it draws, and input goes to the topmost one of the last frame. The pages share its small host API (`over`, `hit`, `clip`, `scroll`, `drag`, `menu`, `toast`, `confirm`, `animate`, text fields).

- **Sidebar**: the Σ mark and version; Home; the categories (icon tile, name, how many modules Lite lists in it); then Profiles, Settings and Music (the music player stands where a scripts entry would be). The account chip sits at the bottom. Under 600 px the sidebar shrinks to icons.
- **Modules** (a category): title with "N modules · M on", a search field over every category (typing anywhere on Home or a list, `/` or Ctrl+F) and an All/On/Off filter. The list is on the left and the chosen module's page on the right, or one at a time when narrow.
  - Rows: name, description, key chip, switch, and an orange dot when a setting differs from its default. Left-click selects, right-click or the switch toggles, middle-click binds.
  - The module's page: switch, Keybind (click to bind, right-click to clear), Bind Mode (Toggle/Hold), then the settings with "N modified" and Reset all. Controls are as before: switches, sliders (scroll to step, click the value to type), segmented controls or a pop-up menu, colour well with swatches and hex, text fields, key chips, editors for item lists.
  - ←/→ step categories, ↑/↓ the list, Enter or Space toggles.
- **Home** (`LiteHomePage`): greeting, a banner with the face, server, game mode, players online and ping; statistics for this server or all servers (playtime, kills, deaths, K/D, each with what this session added); the modules switched on most often this week (each switch-on counts once, so modules left on all the time don't crowd the top); a monitor of frame time, latency and memory over 30 s, 1 min or 2 min; and the client's state (modules on, profile, tick time, GC, event errors, music, recording).
- **Profiles** (`LiteProfilesPage`, `ProfileStore`): a searchable list and the chosen profile with Load, Save current, Duplicate, Export, Delete; numbers; name, description, tags and game-version range; per-category on/total (all on/all off for the profile in use); changed settings; version history (30 kept) with Compare and Restore, compared with any version or with the modules as they are; reset modules; Import and New. Profiles are local only. Closing the GUI saves the profile in use as a new version if anything changed.
- **Settings** (`LiteSettingsPage`, `LiteGuiSettings`, config key `liteGui`): General (client language, start page), Appearance (live preview, Light / Dark / Liquid Glass, accent swatches and hex, glass opacity, blur, animation speed, corner radius, animations, backdrop blur, glass decorations, background picture, Helvetica Neue or Sigma Classic), ClickGUI (descriptions, compact rows), Controls, Performance, Notifications (module banners), Privacy (record statistics, streamer mode, clear statistics), Advanced, About.
- **Music** (`LiteMusicPage`): the client's music player fills the whole window, with no sidebar; "—" at the top right goes back to the page it was opened from.
  - Left: Discover, Search, Hot, Daily and Playlists, then the NetEase account (sign in by QR code, sign out) and the lyrics source.
  - Middle: Discover shows recommended playlists (the charts when signed out) as cards with ‹ › paging, then a list of songs with Play All. Song rows have a heart (local favourites), a "…" menu and a right-click menu (play next, add to queue).
  - Right: Now Playing (cover, title, word-by-word lyrics) or Queue, then progress, shuffle, previous/play/next, repeat, volume, a lyrics toggle and full screen (large lyrics).
  - Below 560 px the right column becomes a mini player. Space plays or pauses, ←/→ seek.
- **Theme**: `LiteTheme` builds the palette from the theme, accent and opacity, and makes it current only while the window draws; the main menu keeps Lite's light palette. The in-game HUD follows the chosen theme (`LiteTheme.hud()`): white glass on Light, smoked glass with light text on Dark, clearer glass with a brighter rim on Liquid Glass. Text follows the client's language (`Lite.chinese()`).
- **Statistics**: `ClientStats` keeps playtime, kills (a player hit in the last 6 s who then died), deaths per server and how often each module was switched on (per day, the last seven days) in `stats.json`, and samples frame time, latency, memory and tick time twice a second.
- **Accounts** (`LiteAccountsPage`): the main menu's Accounts icon and account capsule open the same window on its own (`LiteClickGuiScreen.accounts(parent)`), in the ClickGUI's theme, with no sidebar; closing it returns to the menu. In game, the account card at the foot of the sidebar opens the same page in the ClickGUI ("—" goes back); switching there waits for the title screen, and the page says so.
  - Left: "Alt Manager", Add account, a search, and the saved accounts (face, name, Microsoft/Offline). The one in use is first with a green "In use"; the one chosen for the next launch is marked. Double-click switches, right-click opens the menu.
  - Right: the chosen account as a 3D figure that leans toward the pointer and turns when dragged, its name and type, Switch account, and "…" (switch now, use on next launch, copy name or UUID, use the launcher's account, delete with a second confirmation).
  - Add account replaces the right side: Microsoft (device-code sign-in in the browser, the code shown large), Offline (a name, 3–16 letters, digits or _) and NetEase (import a credential from the clipboard, or remove the session).
  - Sign-ins, switching and storage are `AccountOps` and `SigmaAccountManager`, as in the other themes. Switching works only from the title screen.
- **Motion**: the window opens with a spring and closes with a short fade through `SigmaClickGui.beginClose`; pages fade and rise in.
- **Input state**: key capture, text editing and slider drags for module settings come from the shared `ClickGuiInteractions` (`cancelModuleBind`, `commitEditing` as before).

`LiteModules` decides what is listed: every shared module (`ModuleStyleFilter.SHARED`), plus the three presentation-supplied ones Lite's HUD draws (Keyboard, TargetHUD, PotionStatus). Jello's and SigmaModern's own widgets would do nothing in Lite, so they are left out, from the ArrayList too.

## In-game HUD

`LiteHud` draws from marked hooks in `Hud`. The modules keep the policy and Lite does the drawing:

- **Wordmark** (top left): a glass capsule with the Σ mark, "Sigma Lite" and the time.
- **TabGUI** (`TabGui`, shared): two glass lists with category tiles. A white lens slides over the selection, and the module list shows a green dot for modules that are on. It lays out every category with `ModuleStyleFilter.SHARED`. Its Background setting sets how frosted it is, and Keybinds shows keys.
- **Keyboard**: glass keycaps, W A S D and, optionally, LMB/RMB with CPS. A pressed key frosts over, shrinks a little and turns blue. Scale and Background apply.
- **ArrayList** shows enabled modules in connected glass rows. Each row fits its category dot, name and current mode. The Lite setting **Stuff** shows the mode by default for modules that have one. Rows read from top to bottom by display name by default, including in the bottom-right corner.
  - With Animations on, a row opens at its sorted position and settles with a soft bounce. When the module switches off, its row contracts smoothly as the neighbouring rows close the gap.
  - Controls include Position, Sort, Stuff, Hide Visuals, Font Size, Spacing, Background, Blur and Blur Strength. Background adjusts how frosted the glass looks.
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
- **Now playing** (`LiteMusicHud`, Settings → Notifications): bottom left, a glass card with the cover, "title · artist" and the current lyric line swept word by word, over a spectrum in the cover's colour (`ModernCoverColors.accentOf`, eased when the song changes; the accent when the cover has no colour to pick). Hidden while chat is open. World lyrics can be switched on beside it.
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
- **Server list signal**: five rounded bars in place of vanilla's ping sprite (from a marked hook in `ServerSelectionList`), lit green, yellow or red by latency. While a server is pinged, Modern's loading wave runs up the bars in the ClickGUI accent; Dark brightens it a little, and Liquid Glass makes the bars clearer with a white sheen. An unreachable or incompatible server shows a red or orange cross.

## Mode selector

`ModeSelectScreen` is shared by every mode, and it is drawn with Lite's primitives (`LiteShapes`, `LiteText`, `LiteIcons`) and `ModeSelectArt`. The layout follows a 1672×941 design canvas and scales to fit the screen:

- **Backdrop**: deep night blue with slowly drifting violet and blue glows (`LiteShapes.blob`), no bitmap.
- **Title**: "SIGMA" with a small "PROD" beside its cap top, in Helvetica Neue Medium.
- **Cards**: dark glass with a top-lit hairline rim, each painted once by Skia at device pixels and cached per size (`ModeSelectArt.card`); the text goes on live.
  - No Addons across the top: the left of `noaddons.png` fading into the glass.
  - Classic and Jello side by side: Classic over a violet wash with Sigma 5's TabGUI in miniature (the real `Client.RELEASE_TARGET` in green), Jello with its light wordmark and pale category list.
  - **Modern / Lite** starts collapsed. Click the header to expand or collapse it without changing the mode. Esc folds it first and keeps the initial mode selection mandatory. When folded, the header names the active variant if either is in use.
  - Expanding reveals a wide card cut on a diagonal (`SPLIT_TOP` 60.5 % to `SPLIT_BOTTOM` 50 % of the width). Click the left half for SigmaModern (`modern/card.png`) or the right for Sigma Lite (`lite/card.png`). Both the artwork and the pointer follow the same line (`ModeSelectArt.splitAt`).
- Every card says `ModeSelectArt.VERSIONS` ("1.0 - " and the game's version): the presentations share one protocol translator, so they reach the same servers.
- **Motion**: the title, the cards and the social row spring up one after another when the screen opens; a card lifts and lightens under the pointer (the wide card lights only the hovered half). The mode in use carries a small "In use" capsule with a green dot.
- **Foot**: YouTube, Reddit and Discord marks (`LiteIcons`), decoration only: the client has no links for them.

## Verification

Run these with `CLIENT_MODE=SIGMA_LITE`:

```bash
CLIENT_MODE=SIGMA_LITE scripts/capture.sh menu.png 200
CLIENT_MODE=SIGMA_LITE scripts/capture.sh gui.png 240 -Dsigma.debug.openGui=SIGMA_LITE
CLIENT_MODE=SIGMA_LITE scripts/capture.sh page.png 240 -Dsigma.debug.openGui=SIGMA_LITE -Dsigma.debug.modernPreviewView=DETAIL:KillAura
CLIENT_MODE=SIGMA_LITE scripts/capture.sh search.png 240 -Dsigma.debug.openGui=SIGMA_LITE -Dsigma.debug.modernPreviewView=SEARCH:auto
CLIENT_MODE=SIGMA_LITE scripts/capture.sh options.png 240 -Dsigma.debug.openScreen=OPTIONS
```

`modernPreviewView` takes `CATEGORY:<category>`, `DETAIL:<module>`, `SEARCH:<text>`, `PAGE:HOME|PROFILES|SETTINGS|MUSIC` or `SETTINGS:<section>` (e.g. `SETTINGS:Appearance`) for Lite's ClickGUI.

For the HUD:

1. Join the local server with `CLIENT_MODE=SIGMA_LITE SERVER=127.0.0.1:25565 scripts/game.sh start -Dsigma.debug.enableModules=ArrayList,TabGUI,Keyboard,PotionStatus,TargetHUD,KillAura`.
2. Set up the state:
   - give effects with `server.sh cmd`;
   - summon an invulnerable husk in front of the player for the target card;
   - step the TabGUI with `game.sh key Right`/`Down`/`Return` to see the toggle banner.
3. Take a screenshot.

Tests: `LiteMotionTest` (spring, approach, nested fades, colour helpers), `LiteModulesTest` (what Lite lists) and `ClickGuiInteractionsTest` (the two helpers above).
