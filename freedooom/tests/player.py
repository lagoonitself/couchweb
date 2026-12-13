"""Historical comparison fixture. Not a test of site playback in alpha3."""
from pathlib import Path
import shutil
from playwright.sync_api import sync_playwright

script = Path(__file__).with_name('player.js')
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=shutil.which('chromium'))
    page = browser.new_page()
    page.add_init_script(path=script)
    page.route('https://screen.invalid/', lambda r: r.fulfill(
        content_type='text/html', body='<iframe src="https://media.invalid/"></iframe>'))
    page.route('https://media.invalid/', lambda r: r.fulfill(
        content_type='text/html', body="""<video></video><script>
        const v=document.querySelector('video')
        Object.defineProperties(v,{duration:{value:7200},videoHeight:{value:1080}})
        window.hls={media:v,audioTracks:[{name:'English'},{name:'Telugu'}],audioTrack:0,
          subtitleTracks:[{lang:'French'}],subtitleTrack:-1,
          levels:[{height:720},{height:1080}],currentLevel:-1}
        </script>"""))
    page.goto('https://screen.invalid/')
    page.wait_for_function('freedooomMedia("",false).height===1080')
    state = page.evaluate('freedooomMedia("",false)')
    assert state['quality']==['Auto','720p','1080p']
    assert state['subs']==['Off','French'] and state['audio']==['English','Telugu']
    page.evaluate("""() => {
      for(const cmd of ['audio:1','quality:2','subs:1','seek:1234'])
        freedooomMedia(cmd,false)
    }""")
    frame=page.frames[1]
    frame.wait_for_function('v.currentTime===1234')
    assert frame.evaluate('hls.audioTrack===1 && hls.currentLevel===1 && hls.subtitleTrack===0')
    page.evaluate('freedooomMedia("subs:0",false)')
    frame.wait_for_function('hls.subtitleTrack===-1 && !hls.subtitleDisplay')
    browser.close()
    print('Embedded seek, audio, subtitles and quality passed')
