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
    page.keyboard.press('ArrowDown')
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
    page.keyboard.press('ArrowUp')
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
    page.keyboard.press('ArrowUp')
    page.wait_for_function("document.activeElement.textContent==='Off'",timeout=1800)
    page.keyboard.press('ArrowDown')
    assert page.evaluate("document.activeElement.textContent")=='English'
    assert page.evaluate("freedooomRemote('Close')")
    # Two separate toolbars, no color keys: Up for tracks, Down for quality.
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
    page.wait_for_function("document.activeElement.textContent==='Auto'",timeout=1800)
    page.keyboard.press('ArrowDown')
    assert page.evaluate("document.activeElement.textContent")=='1080p'
    assert page.evaluate("freedooomRemote('Close')")
    page.keyboard.press('ArrowUp')
    page.wait_for_function("document.activeElement.textContent==='Off'",timeout=1800)
    page.keyboard.press('ArrowLeft')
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
        assert page.evaluate("freedooomRemote('ArrowUp')"),name
        frame.wait_for_function("document.activeElement.textContent==='French'",timeout=2000)
        page.keyboard.press('Enter')
        assert frame.locator('body').get_attribute('data-subtitle')=='French',name
    print(len(links),'movie routes: offline embedded audio, quality and subtitles passed')
    assert not errors, errors
    browser.close()
    print('Site settings and subtitles passed')
