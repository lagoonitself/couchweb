# Landing page

`site/`, plain files without a framework or library, for Cloudflare Pages. The owner chose the idea on 2026-12-26: "Lights down. Perfect. Go with this", and asked for "a little bit colourful" and nothing from Lagoon Music's page.

## The idea

The page is a living room at night, seen from behind a red sofa. As you scroll, the lamp dims, the TV turns on and its light fills the room, and you move closer until the app fills the screen. After that, two more rooms and the living room again.

1. **Lights down.** The words sit on the back of the sofa, with the visitor's own download and "Put it on your TV".
2. **Made for the sofa.** The TV has become the page: the real app, edge to edge.
3. **Fell asleep halfway?** A phone on a bedside table. The bedside lamp goes out as you pass.
4. **Pick your language once.** Language names in their own letters, on the wall, between lamp light and TV light.
5. **For when the sofa is taken.** A computer on a desk by a window at night.
6. **What are we watching?** The living room again. Pick a film or switch the lamp, and the room's light follows. Scrolling on turns the lamp up and puts the number 6376406 on the TV, with the steps.
7. **Get Lagoon Movies.** The visitor's own device comes first, in white. Then the few things worth knowing, and the credits.

## Rules

- **Colour is light.** It comes from the lamp, the TV, the moon and the city, falling on things in the rooms. Buttons, cards and page backgrounds stay black and white. Never tint them to match a film.
- **Only Sintel, Tears of Steel and Big Buck Bunny**, © Blender Foundation, CC BY 3.0, credited in the footer. No studio posters, stills or titles, also not inside pictures of the app.
- The phone has pictures of its own, made with a taller camera. It isn't the desktop picture cropped.
- The wheel scrolls normally. The download is always in the bar.

## How it works

- The rooms are drawn by a small light simulation (a path tracer) in WebGL, run once on a computer. The shapes are made in code, and no 3D model or photo is used. That code isn't in the project yet: it was left in `/home/anil/.cache/lagoon-landing/pt/`, and needs a home if the rooms are to be changed later.
- For the living room, the light of the lamp, the TV and the moon are separate pictures (`site/room/`). `room.js` adds them together, so each can dim and change colour. The TV's light takes its colours from the film's picture, at the left, middle and right (`films/glow.js`). The walls, floor and sofa have their real places, so moving closer looks right.
- `page.js` turns scrolling into the steps. `start.js` picks the visitor's download before the page is drawn.
- With reduced motion, without scripts or without WebGL 2, still pictures of the room stand in and the sections simply follow each other. With reduced motion the films and the lamp can still be picked.
- `_redirects` has the short addresses, `/tv` for typing with a remote. `_headers` allows only the site's own files: no inline scripts or styles.

## Not confirmed by the owner yet

The wording, the furniture, and publishing it at lagoon-movies.pages.dev.

## Rejected

- Music's black hole as the opening, with the TV logo inside it (2026-12-26: "That's the music thing, not this. This should have something different."). Don't reuse the rings.
- Everything else from Music's page: the drawn TV, remote, laptop and phone, the split headlines and the section order (2026-12-26: "trash everything you have from music, the laptop and everything").
- Tried while building and dropped: a phone lying on a duvet. The folds looked like sand dunes.
