"""Phone-sized preview of the library UI with offline mocks. Saves screenshots to argv[1]."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import json, shutil, sys

assets = Path(__file__).resolve().parents[1] / 'assets'
out = Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
width = int(sys.argv[2]) if len(sys.argv) > 2 else 412
height = int(sys.argv[3]) if len(sys.argv) > 3 else 915
history = {
    'movie:tt8178634': {'seconds': 3600, 'duration': 11220, 'completed': False, 'updated': 2,
        'meta': {'id': 'tt8178634', 'imdb_id': 'tt8178634', 'type': 'movie', 'name': 'RRR', 'poster': 'art/8178634poster.jpg'}},
}

def route(r):
    url = r.request.url
    if not url.startswith('https://movies.freedooom.invalid/'):
        return r.continue_() if url.startswith('https://images.metahub.space/') or 'cinemeta' in url else r.abort()
    path = url.split('invalid/')[-1]
    if path in ('', 'catalog.json', 'direct.json', 'backends.json', 'manrope.woff2') or path.startswith(('art/', 'fonts/')):
        r.fulfill(path=assets / (path or 'index.html'))
    elif path == 'progress': r.fulfill(json=history)
    elif path == 'pref': r.fulfill(body='Original')
    elif path == 'providers':
        r.fulfill(json=json.loads((assets / 'providers.json').read_text()))
    elif path == 'sites': r.fulfill(json=['LE MOVIE', 'Catflix', '7Movies'])
    elif path.startswith('similar'):
        r.fulfill(json=json.loads((assets / 'catalog.json').read_text())[5:14])
    else: r.fulfill(body='')

with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=shutil.which('chromium'), args=['--no-sandbox'])
    ctx = browser.new_context(viewport=dict(width=width, height=height), device_scale_factor=2,
                              is_mobile=width < 700, has_touch=True)
    page = ctx.new_page()
    errors = []
    page.on('pageerror', lambda e: errors.append(str(e)))
    page.on('console', lambda m: m.type == 'error' and errors.append(m.text))
    page.route('**/*', route)
    page.goto('https://movies.freedooom.invalid/')
    page.evaluate("() => { window.visits=[]; openSite=(...a)=>visits.push(a); notifyAudio=()=>{} }")
    page.wait_for_selector('.hero .play')
    page.wait_for_timeout(1500)
    shot = lambda name: page.screenshot(path=str(out / f'{name}.png'))
    shot('01-home')
    page.evaluate("() => document.querySelector('main').scrollTo(0, 700)"); page.wait_for_timeout(400)
    shot('02-home-scrolled')
    page.evaluate("() => document.querySelector('main').scrollTo(0, 0)")
    page.locator('.hero .info').tap(); page.wait_for_timeout(900)
    shot('03-detail')
    page.evaluate("() => document.querySelector('aside').scrollTo(0, 500)"); page.wait_for_timeout(300)
    shot('04-detail-scrolled')
    page.evaluate("() => document.querySelector('aside').scrollTo(0, 0)")
    page.locator('aside .change').tap(); page.wait_for_timeout(400)
    shot('05-sources-sheet')
    page.locator('.scrim:not([hidden]) footer button').tap(); page.wait_for_timeout(200)
    page.locator('aside .play').tap(); page.wait_for_timeout(200)
    assert page.evaluate('visits.length') == 1, 'play did not start'
    page.locator('aside .close').tap(); page.wait_for_timeout(300)
    page.locator('nav.tabs button', has_text='Discover').tap(); page.wait_for_timeout(500)
    shot('06-discover')
    page.locator('.category', has_text='Telugu').tap(); page.wait_for_timeout(800)
    shot('07-collection')
    page.locator('.page-back').tap(); page.wait_for_timeout(300)
    page.locator('nav.tabs button', has_text='Search').tap(); page.wait_for_timeout(300)
    page.locator('.page input').fill('ba'); page.wait_for_timeout(700)
    shot('08-search')
    page.locator('nav.tabs button', has_text='My list').tap(); page.wait_for_timeout(300)
    shot('09-mylist')
    page.locator('header .profile').tap(); page.wait_for_timeout(300)
    shot('10-profile')
    page.locator('.scrim:not([hidden]) .choices button', has_text='Providers').tap(); page.wait_for_timeout(500)
    shot('11-providers')
    # Series detail with episodes (network: Cinemeta)
    page.locator('nav.tabs button', has_text='Home').tap(); page.wait_for_timeout(600)
    page.evaluate("() => openMovie(starterShows[0])"); page.wait_for_timeout(3500)
    page.evaluate("() => { const h=document.querySelector('.ep-host'); if(h) document.querySelector('aside').scrollTo(0, h.offsetTop-60) }")
    page.wait_for_timeout(1200)
    shot('12-episodes')
    # horizontal overflow check
    over = page.evaluate("() => [...document.querySelectorAll('body *')].filter(e=>{const r=e.getBoundingClientRect();return r.width>0&&r.right>innerWidth+1&&!e.closest('.strip,.season-tabs,.row')}).map(e=>e.className||e.tagName).slice(0,8)")
    print('overflow:', over)
    print('errors:', errors)
    browser.close()
