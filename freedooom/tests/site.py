"""TV remote navigation of provider-owned controls; no Freedooom player UI."""
from pathlib import Path
import shutil
import subprocess
from playwright.sync_api import sync_playwright

script = Path(__file__).resolve().parents[1] / 'assets/site.js'
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=shutil.which('chromium'))
    page = browser.new_page()
    errors = []
    page.on('pageerror', lambda exc: errors.append(str(exc)))
    page.route('**/*', lambda r: r.fulfill(content_type='text/html', body="""
        <video id="video-element"></video>
        <button aria-label="Settings" onclick="menu.hidden=false">Gear</button>
        <div role="dialog" id="menu" hidden>
          <button onclick="this.textContent='Quality options'">Quality 720p</button>
          <button disabled>Audio</button><br>
          <button onclick="menu.hidden=true;languages.hidden=false">Subtitles Off</button>
          <button>Close</button>
        </div>
        <div role="dialog" id="languages" hidden>
          <button>English</button><br><button onclick="this.textContent='French enabled'">French</button>
        </div>
        <a href="/" id="back">Back to home</a>
    """))
    page.add_init_script(path=script)
    page.goto('https://catflix.mov/media/tmdb-movie-603-the-matrix')
    # Down highlights Settings button on the player bar; Enter opens it
    page.keyboard.press('ArrowDown')
    page.wait_for_function("document.activeElement.getAttribute('aria-label')==='Settings'", timeout=2000)
    page.keyboard.press('Enter')
    page.locator('#menu').wait_for(timeout=2000)
    page.wait_for_function("document.activeElement.textContent==='Quality 720p'", timeout=2000)
    page.keyboard.press('ArrowDown')
    page.keyboard.press('Enter')
    page.locator('#languages').wait_for(timeout=2000)
    page.wait_for_function("document.activeElement.textContent==='English'", timeout=2000)
    page.keyboard.press('ArrowDown')
    page.keyboard.press('Enter')
    assert page.get_by_text('French enabled').is_visible()
    page.reload()
    # Direct Captions shortcut opens Subtitles immediately
    assert page.evaluate("freedooomRemote('Subtitles')")
    page.locator('#languages').wait_for(timeout=2000)
    # Catflix unmounts its toolbar and uses plain divs for the mobile sheets.
    page.evaluate("""() => {
      document.body.innerHTML=`<video id="video-element"></video>
        <section hidden><button>HQ Quality 1080p</button>
        <button>Subtitles Off</button>
        <button onclick="this.parentElement.hidden=true">Close</button></section>`
    }""")
    assert page.evaluate("freedooomRemote('ArrowDown')")=='wake'
    page.evaluate("""() => {
      const gear=document.createElement('button')
      gear.innerHTML='<svg><path d="M48.4,24.2c0-1 0-2 0-3"/></svg>'
      gear.onclick=()=>document.querySelector('section').hidden=false
      document.body.append(gear)
    }""")
    page.wait_for_function("document.activeElement.tagName==='BUTTON'",timeout=2000)
    page.keyboard.press('Enter')
    page.wait_for_function("document.activeElement.textContent==='HQ Quality 1080p'",timeout=2000)
    assert page.evaluate("freedooomRemote('Close')")
    assert page.locator('section').is_hidden()
    assert not page.evaluate("freedooomRemote('Close')")
    # A dialog can wrap the whole player while the actual sheet animates in.
    page.evaluate("""() => {
      document.body.innerHTML=`<div id="player">
        <video id="video-element"></video><button>Music</button>
        <a href="/">Back to home</a>
        <button onclick="player.setAttribute('role','dialog');setTimeout(()=>sheet.hidden=false,220)">CC</button>
        <section id="sheet" hidden><button>Subtitles</button><button>Customize</button>
          <button>Off</button><button>English</button>
          <button onclick="sheet.hidden=true;player.removeAttribute('role')">Close</button>
        </section></div>`
    }""")
    assert page.evaluate("freedooomRemote('Subtitles')")
    page.wait_for_function("document.activeElement.textContent==='Off'",timeout=1800)
    page.keyboard.press('ArrowDown')
    assert page.evaluate("document.activeElement.textContent")=='English'
    assert page.evaluate("freedooomRemote('Close')")
    # Two separate player buttons: highlight with Down, move horizontally with Left/Right, click with Enter.
    page.evaluate("""() => {
      document.body.innerHTML=`<div class="player"><video></video>
        <button id="lbQuality" onclick="quality.hidden=!quality.hidden">Quality Auto</button>
        <button id="lbSubs" onclick="audio.hidden=!audio.hidden">Audio &amp; Subtitles</button>
        <div class="lb-menu" id="audio" hidden>
          <div class="lb-cols" style="display:flex">
            <div class="lb-col">Audio<br><button>Original</button><br><button>Hindi</button></div>
            <div class="lb-col">Subtitles<br><button>Off</button><br><button>English</button></div>
          </div>
          <button>Customize appearance</button>
        </div>
        <div class="lb-menu" id="quality" hidden>
          <div class="lb-cols"><button>Auto</button><br><button>1080p</button></div>
        </div></div>`
    }""")
    page.keyboard.press('ArrowDown')
    page.wait_for_function("document.activeElement.id==='lbQuality'",timeout=1800)
    page.keyboard.press('Enter')
    page.wait_for_function("document.activeElement.textContent==='Auto'",timeout=1800)
    page.keyboard.press('ArrowDown')
    assert page.evaluate("document.activeElement.textContent")=='1080p'
    assert page.evaluate("freedooomRemote('Close')")
    page.keyboard.press('ArrowDown')
    page.keyboard.press('ArrowRight')
    page.wait_for_function("document.activeElement.id==='lbSubs'",timeout=1800)
    page.keyboard.press('Enter')
    page.wait_for_function("document.activeElement.textContent==='Original'",timeout=1800)
    page.keyboard.press('ArrowDown')
    assert page.evaluate("document.activeElement.textContent")=='Hindi'
    page.keyboard.press('ArrowRight')
    assert page.evaluate("document.activeElement.textContent")=='English'
    page.keyboard.press('ArrowDown')
    assert page.evaluate("document.activeElement.textContent")=='Customize appearance'
    assert page.evaluate("freedooomRemote('Close')")
    # A player with a custom settings panel, not native buttons.
    page.evaluate("""() => {
      document.body.innerHTML=`<div class="art-video-player"><video></video>
        <div class="art-control-setting" onclick="settings.hidden=!settings.hidden">Gear</div>
        <div class="art-setting-panel art-current" id="settings" hidden>
          <div class="art-setting-item">Quality</div>
          <div class="art-setting-item" onclick="this.textContent='Audio languages'">Audio</div>
        </div></div>`
    }""")
    page.keyboard.press('ArrowDown')
    page.keyboard.press('Enter')
    page.wait_for_function("document.activeElement.textContent==='Quality'",timeout=1800)
    page.keyboard.press('ArrowDown')
    page.keyboard.press('Enter')
    assert page.get_by_text('Audio languages').is_visible()
    assert page.evaluate("freedooomRemote('Close')")
    # A nested third-party player is not focused when the movie opens. Start
    # each action at the top level, as Android's evaluateJavascript does.
    links = subprocess.check_output(['java','-cp',str(script.parents[1]/'build/checks'),
        'com.freedooom.tv.Providers','--links','603','The Matrix'],text=True).splitlines()
    assert len(links)==21
    shell='<iframe width="860" height="460" src="https://embed.invalid/player"></iframe>'
    embed="""
      <div class="player"><video></video>
        <button class="lb-btn" onclick="q.hidden=!q.hidden">Quality Auto</button>
        <button onclick="tracks.hidden=false">Audio &amp; Subtitles</button>
        <div class="panel subs-panel" id="tracks" hidden>
          <button onclick="languages.hidden=false;tracks.hidden=true">Audio tracks</button><br>
          <button onclick="captions.hidden=false;tracks.hidden=true">Subtitles</button>
        </div>
        <div class="panel" id="captions" hidden>
          <button onclick="document.body.dataset.subtitle='French'">French</button>
        </div>
        <section role="menu" id="languages" hidden>
          <button disabled>Unavailable</button>
          <div role="menuitemradio">English</div>
          <div role="menuitemradio" onclick="document.body.dataset.track='German'">German</div>
          <button onclick="languages.hidden=true">Close</button>
        </section>
        <div class="panel quality-panel" id="q" hidden>
          <button>720p</button><button>1080p</button>
        </div>
        <div role="dialog" style="opacity:0;pointer-events:none"><button>Hidden server</button></div>
      </div>"""
    page.route('**/*',lambda r:r.fulfill(content_type='text/html',
        body=embed if r.request.url.startswith('https://embed.invalid/') else shell))
    for line in links:
        name,url=line.split('\t')
        page.goto(url)
        frame=page.frames[1]
        page.wait_for_function("freedooomRemote('Audio')===true",timeout=1800)
        frame.wait_for_function("document.activeElement.textContent==='English'",timeout=2000)
        page.keyboard.press('ArrowDown')
        page.keyboard.press('Enter')
        assert frame.locator('body').get_attribute('data-track')=='German',name
        assert page.evaluate("freedooomRemote('Close')"),name
        frame.locator('#languages').wait_for(state='hidden',timeout=1200)
        assert page.evaluate("freedooomRemote('Quality')"),name
        frame.wait_for_function("document.activeElement.textContent==='720p'",timeout=2000)
        page.keyboard.press('ArrowRight')
        assert frame.evaluate("document.activeElement.textContent")=='1080p',name
        assert page.evaluate("freedooomRemote('Close')"),name
        frame.locator('#q').wait_for(state='hidden',timeout=1200)
        assert page.evaluate("freedooomRemote('Subtitles')"),name
        frame.wait_for_function("document.activeElement.textContent==='French'",timeout=2000)
        page.keyboard.press('Enter')
        assert frame.locator('body').get_attribute('data-subtitle')=='French',name
    print(len(links),'movie routes: offline embedded audio, quality and subtitles passed')

    # --- Extended tests: Controls Bar (Music / Skip Intro / Servers), Slider, Carousel, Playback/Seek, Onboarding, Submenu Back ---
    page.route('**/*', lambda r: r.fulfill(content_type='text/html', body="""
      <div class="player" style="position:relative;width:900px;height:500px">
        <video id="video-element" style="width:900px;height:500px"></video>
        <div style="display:flex;gap:12px">
          <button aria-label="Music" onclick="document.body.dataset.music='on'">Music</button>
          <button aria-label="Skip Intro" onclick="document.body.dataset.skipped='1'">Skip Intro</button>
          <button aria-label="Settings" onclick="panel.hidden=false">Gear</button>
          <a href="/">Back to home</a>
        </div>
        <div role="menu" id="panel" hidden style="width:240px;overflow-x:hidden;position:relative">
          <button aria-label="Close settings" onclick="panel.hidden=true">Close</button>
          <div id="rootPane" style="display:flex;flex-direction:column;gap:8px">
            <button onclick="rootPane.hidden=true;subPane.hidden=false">Subtitles</button>
            <input type="range" aria-label="Volume" min="0" max="100" step="10" value="50">
          </div>
          <div id="subPane" hidden style="display:flex;flex-direction:column;gap:8px">
            <button onclick="subPane.hidden=true;rootPane.hidden=false">Go back</button>
            <button onclick="document.body.dataset.sub='Telugu'">Telugu</button>
          </div>
          <div style="position:absolute;left:320px;top:0;width:200px">
            <button>Offscreen Carousel Item</button>
          </div>
        </div>
      </div>
    """))
    page.goto('https://catflix.mov/media/tmdb-movie-603-the-matrix')
    # 1. Direct seek & play/pause via freedooomRemote
    page.evaluate("""() => {
      const v = document.querySelector('video')
      let t = 120, p = false
      Object.defineProperties(v, {
        duration: { value: 3600 },
        currentTime: { get: () => t, set: val => { t = val } },
        paused: { get: () => p },
        ended: { value: false }
      })
      v.play = () => { p = false; return Promise.resolve() }
      v.pause = () => { p = true }
    }""")
    assert page.evaluate("freedooomDispatch('ArrowRight')") == '1:0'
    assert page.evaluate("document.querySelector('video').currentTime") == 130
    assert page.evaluate("freedooomDispatch('ArrowLeft')") == '1:0'
    assert page.evaluate("document.querySelector('video').currentTime") == 120
    assert page.evaluate("freedooomRemote('PlayPause')") is True
    assert page.evaluate("document.querySelector('video').paused") is True
    assert page.evaluate("freedooomRemote('PlayPause')") is True
    assert page.evaluate("document.querySelector('video').paused") is False

    # 2. Controls Bar Mode reaches Music & Skip Intro cleanly, excludes Back to home
    assert page.evaluate("freedooomDispatch('Controls')") == '1:1'
    # Navigate left/right until Music is focused and click it
    for _ in range(4):
        if page.evaluate("document.activeElement.getAttribute('aria-label')") == 'Music':
            break
        page.keyboard.press('ArrowLeft')
    assert page.evaluate("document.activeElement.getAttribute('aria-label')") == 'Music'
    page.keyboard.press('Enter')
    assert page.locator('body').get_attribute('data-music') == 'on'
    assert page.evaluate("freedooomRemote('Close')")

    # 3. Carousel offscreen item ignored, slider adjusted via Left/Right, submenu Back steps back one level
    assert page.evaluate("freedooomDispatch('ArrowDown')") == '1:1'
    for _ in range(4):
        if page.evaluate("document.activeElement.getAttribute('aria-label')") == 'Settings':
            break
        page.keyboard.press('ArrowRight')
    assert page.evaluate("document.activeElement.getAttribute('aria-label')") == 'Settings'
    page.keyboard.press('Enter')
    page.wait_for_function("document.activeElement.textContent==='Subtitles'", timeout=1500)
    page.keyboard.press('ArrowDown')
    assert page.evaluate("document.activeElement.getAttribute('aria-label')") == 'Volume'
    page.keyboard.press('ArrowRight')
    assert page.evaluate("document.activeElement.value") == '60'
    page.keyboard.press('ArrowUp')
    page.keyboard.press('Enter')
    page.wait_for_function("document.activeElement.textContent==='Telugu'", timeout=1500)
    # First Close steps back from submenu to root settings pane
    assert page.evaluate("freedooomRemote('Close')")
    page.wait_for_function("document.activeElement.textContent==='Subtitles'", timeout=1500)
    # Second Close dismisses settings panel
    assert page.evaluate("freedooomRemote('Close')")
    assert page.locator('#panel').is_hidden()

    # 4. Cross-frame Controls Bar top escape reaches top-frame Servers & Mode button
    top_with_server = """
      <button aria-label="Servers & Mode" onclick="srv.hidden=false">Servers & Mode</button>
      <div class="unified-server-menu" id="srv" hidden>
        <button onclick="document.body.dataset.server='Atlas'">Atlas</button>
      </div>
      <iframe width="860" height="460" src="https://embed.invalid/bar"></iframe>
    """
    embed_bar = """
      <div class="player"><video style="width:800px;height:400px"></video>
        <button aria-label="Settings">Settings</button>
      </div>
    """
    page.route('**/*', lambda r: r.fulfill(content_type='text/html',
        body=embed_bar if r.request.url.startswith('https://embed.invalid/') else top_with_server))
    page.goto('https://7movies.mn/movie/603/watch')
    page.wait_for_function("freedooomRemote('Controls')===true", timeout=1800)
    page.frames[1].wait_for_function("document.activeElement.getAttribute('aria-label')==='Settings'", timeout=1800)
    page.evaluate("freedooomRemote('ArrowUp')")
    page.wait_for_function("document.activeElement.getAttribute('aria-label')==='Servers & Mode'", timeout=1800)
    page.keyboard.press('Enter')
    page.wait_for_function("document.activeElement.textContent==='Atlas'", timeout=1800)
    page.keyboard.press('Enter')
    assert page.locator('body').get_attribute('data-server') == 'Atlas'

    # 5. Onboarding modal & Play landing page CTA
    page.route('**/*', lambda r: r.fulfill(content_type='text/html', body="""
      <button onclick="document.body.dataset.started='yes'">MOVIE Watch now</button>
    """))
    page.goto('https://meowly.qzz.io/watch/movie/603')
    assert page.evaluate("freedooomRemote('Enter')") is True
    assert page.locator('body').get_attribute('data-started') == 'yes'

    assert not errors, errors
    browser.close()
    print('Site settings, controls bar, playback, sliders, carousel and cross-frame tests passed')
