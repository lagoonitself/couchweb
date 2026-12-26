# Landing page

`site/`, plain files without a framework or library, for Cloudflare Pages. The owner chose the idea on 2026-12-26: "Lights down. Perfect. Go with this", and asked for "a little bit colourful" and nothing from Lagoon Music's page.

## The idea

One night, one camera, and every screen is a doorway. The page never cuts to black: the camera goes into one screen and comes out of another on the same shot of the same film.

1. **Lights down.** A living room at night, seen from behind a red sofa. The words sit on the sofa's back, with the visitor's own download and "Put it on your TV". Scrolling dims the lamp and turns the TV on.
2. **Made for the sofa.** The room is lit by the film. Then the camera moves to the TV until the app fills the page, and Sintel starts.
3. **Fell asleep halfway?** Pulling back, the same shot is playing on a phone by the bed. The lamp and the phone go out, and the app is there with Resume. The film goes on and the camera moves into the phone.
4. **Pick your language once.** Inside the film, in a wide cinema frame. Six names, one at a time, each in its own letters on its own shot, placed clear of faces. On a phone the shots fill the page.
5. **For when the sofa is taken.** Pulling back from the last shot, it is on a computer, at a desk behind the sofa. The living room is out of focus behind it.
6. **What are we watching?** The camera goes over the computer to the living room. Pick a film or switch the lamp, and the light follows. Further on the lamp comes up and the TV shows the number 6376406, with the steps.
7. **Get Lagoon Movies.** The visitor's own device comes first, in white. Then the few things worth knowing, the sister app Lagoon Music, and the credits.

## Rules

- **Colour is light.** It comes from the lamp, the TV, the moon and the city, falling on things in the rooms. Buttons, cards and page backgrounds stay black and white. Never tint them to match a film.
- **Only Sintel, Tears of Steel and Big Buck Bunny**, © Blender Foundation, CC BY 3.0, credited in the footer. No studio posters, stills or titles, also not inside pictures of the app.
- The phone has pictures of its own, made with a taller camera. It isn't the desktop picture cropped.
- The wheel scrolls normally. The download is always in the bar.

## How it works

- The rooms are drawn by a small light simulation (a path tracer) in WebGL, run once on a computer. The shapes are made in code, and no 3D model or photo is used. That code is in `brand/rooms/`: the shapes in `pt/*.glsl`, the runs in `pt/final.py` (first living room) and `pt/mid.py` (bedside, desk), and `pt/enc.py` and `pt/enc2.py` turn the results into the site's pictures. Making every room again takes about 30 minutes on a computer with a good graphics card.
- The light of the lamp, the screen and the moon are separate pictures (`site/room/`). `room.js` adds them together, so each can dim and change colour. A screen's light takes its colours from the film's picture (`films/glow.js`). The walls, tables, sofa and screens have their real places, so moving looks right.
- The app and the films are never part of the room's pictures. `room.js` draws them on the screens from full-size pictures (`site/screens/`, `site/films/`), so small text stays sharp. Keep it that way.
- A film follows the part of the screen the page shows (`frame` in `room.js`), so a shot that fills the page looks the same on every device. That hides the cut between rooms.
- `page.js` has the whole night in one list, `T`, in hundredths of the window's height. Change the order and the lengths there. `start.js` picks the visitor's download before the page is drawn.
- Type is Google Sans, medium weight for everything large, with one short quiet line under it.
- With reduced motion, without scripts or without WebGL 2, still pictures of the rooms stand in, drawn by the same code, and the sections simply follow each other. With reduced motion the films and the lamp can still be picked.
- `_redirects` has the short addresses, `/tv` for typing with a remote. `_headers` allows only the site's own files: no inline scripts or styles.

## Publishing

Finished. On 2026-12-26 the owner said "make it live" and asked for Lagoon Music to be mentioned as a sister app: one row after the downloads, with Music's own logo and nothing else from its page. Publish from `main` with `scripts/publish-site.sh`, to the Cloudflare Pages project `lagoon-movies`.

## Rejected

- Music's black hole as the opening, with the TV logo inside it (2026-12-26: "That's the music thing, not this. This should have something different."). Don't reuse the rings.
- Everything else from Music's page: the drawn TV, remote, laptop and phone, the split headlines and the section order (2026-12-26: "trash everything you have from music, the laptop and everything").
- The first middle of the page (2026-12-26: "the languages, the way it is showing our website, the desktop it is showing, it's not natural. I don't feel it is premium. It is sloppy."): app screens blurred because they were part of the traced picture, a list of languages on a wall, and still pictures between black fades. The living room, the lamp and the colours were good.
- Tried while building and dropped: a phone lying on a duvet, whose folds looked like sand dunes.
