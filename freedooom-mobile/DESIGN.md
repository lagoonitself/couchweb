# Freedooom TV

The library uses pure black (#000000), a deep obsidian upper backdrop (#171717 to #000000),
dark elevated surfaces (#121212, #1b1b1b, #242424) with subtle translucent hairline borders,
the red Freedooom arched wordmark (#e50914), white primary text (#ffffff), #e5e5e5 body copy,
and #b8b8b8 supporting text. Reserve green (#46d369) for recommendation matches. Red marks
progress and loading.

Bundle and share one cohesive geometric sans-serif system across both the WebView and Android
native player surfaces: Plus Jakarta Sans (700–800) for display titles and section headings, and
Inter (400–700) for UI controls, body copy, metadata, and tabular numerals (`tnum`), with Noto
Sans / platform fallbacks for regional scripts. Never mix unrelated serif display hacks.

Keep a 4.5vw safe area on either side. The top bar leads to Search, Home, Discover, Languages,
Genres, My list and Providers, with sleek pill sizing that remains proportional at Android TV's
native 960×540dp (2× 1080p) viewport as well as 720p, 1080p and 4K. The profile menu also offers
the preferred audio language. Focus uses a white fill and dark ink (#090909) on controls, and a
crisp white outline on artwork. Primary playback and list actions always sit taller than secondary
utility controls (Audio, More options, Not for me).

Both WebView and native right-side choice drawers share the same #121212 surface, left hairline
border, ≥46dp row height, right-aligned checkmark independent of focus, and footer with Back and
a live tabular item counter. In both menus, OK commits and Back cancels.

In a row, keep portrait covers at 2:3 (`object-fit: cover`). Expand the focused title into a 16:9
still with a summary below. When wide artwork is absent, pair a blurred color-matched ambient
backdrop with a framed full poster positioned clear of episodes and related rails. Category tiles
prefer clean non-duplicate widescreen stills. Bundle starter covers, stills, and font assets for
offline use.

The title screen separates playback and list actions from audio and source choices. Preferred
audio is a default for future titles. Audio track lists the choices on the current stream. Back
from a related title returns to the parent title. Share one easing curve (`cubic-bezier(0.2, 0, 0,
1)` / `PathInterpolator(0.2f, 0f, 0f, 1f)`) with short transitions and honor reduced motion across
both WebView and native views.

Keep provider search, filters, card-styled rows with tabular grade pills, and 12 listings per
page. Distinguish directory grades from video quality. On provider pages, style only the app's
own pointer, focus indicator and transient HUD messages.
