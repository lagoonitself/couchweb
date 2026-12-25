# Lagoon Movies interface

The same look as Lagoon Music, whose `DESIGN.md` is the reference. This file covers the TV, the phone and the laptop.

## Colour

- Always black. Greys are neutral: `#161616` raised, `#242424` controls, `#333` held, `#a3a3a3` quiet text.
- White marks the main action and whatever is chosen or played. There is no accent colour, and no red.
- Only the pictures themselves have colour. Never take a colour from a poster or still for a background, card or button: the owner tried it on 2026-12-26 and found it sloppy. This is where Movies differs from Music.
- Pictures blend into the page, as on Netflix. Home's top film and a film's page run to the edges of the screen, are dark only behind the words, and melt into black at the bottom, where the first row sits on them. Never put them in a box.
- Category tiles are full pictures in colour, darker behind the name.

## Logo

A white TV with two antennas on Music's black tile. `brand/logo.py` draws every icon, the TV banner and the logo in the README's banner. Edit that script, not the drawings.

## Type and icons

- Google Sans with its Indian scripts, bundled. On Android the native screens use `fonts/google-sans.ttf`. mpv has its own two cuts, made by `brand/fonts.py`.
- Icons are Phosphor, regular weight, filled for the chosen tab.

## TV

- Whatever the remote is on turns white with black text. Covers get a white ring.
- The menu is icons at the left. Left from a page's first column opens it and shows the names. Right goes back to where the remote was, and the page doesn't move meanwhile.
- In a row, the cover under the remote opens into a wide still with a summary below.
- Sizes are in `--u`, one hundredth of the screen's width. Keep 5 of them free at the sides.

## Phone and tablet

- Four tabs at the bottom, or down the left side from 700 pixels wide. The top bar names the page and shrinks while scrolling.
- Home's top film fills the top of the screen, behind the title bar, with the words centred where it melts away.
- Menus come up from the bottom.

## Laptop

The TV's page with `desktop.css` over it: the menu stays open as a sidebar, also beside a film's page, and `--u` is smaller.

## Players

Android's `PlayerControls` and mpv's `freedooom.lua` follow the same rules: white for what has been played, round grey buttons, white when chosen.

Animations are small, and all of them stop when the device asks for less motion. Keep the creator's signature in the profile and at the bottom of Home.
