# Landing page

`site/`, plain files without a framework, for Cloudflare Pages. The owner asked for it on 2026-12-26: "Get inspiration from the Lagoon Music landing page and get the same thing for TV version also."

- **The same page as Music's, for films.** Black, white, Google Sans, few words. `hole.js` is Music's opening with the TV logo inside, and scrolling falls into the TV's screen.
- **Then the app** on a TV with a remote to try, on a phone, on a computer, and all together. The screens are pictures of the real app in `site/screens/`.
- **Only openly licensed films** are shown: Sintel, Tears of Steel and Big Buck Bunny, by the Blender Foundation, credited in the footer. No studio posters on this page.
- The big button offers the app for the visitor's own device. `_redirects` has short addresses, `/tv` for typing with a remote.
- `_headers` allows only the site's own files: no inline scripts or styles.
- With motion off everything is simply there. Without scripts `hole.webp` stands in.

Not confirmed by the owner yet: the headline, "Movie night.", and publishing it at lagoon-movies.pages.dev.

## Rejected

- Music's black hole as the opening, with the TV logo inside it (2026-12-26: "That's the music thing, not this. This should have something different."). Movies needs an opening of its own. Don't reuse the rings.
