"""Offline regression suite. Run with Playwright and Chromium installed."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import json, shutil
assets = Path(__file__).resolve().parents[1] / 'assets'
movies = json.loads((assets / 'catalog.json').read_text())
assert len(set(m['lang'] for m in movies)) == 13
assert all((assets / m['poster']).is_file() for m in movies)
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=shutil.which('chromium'), args=['--no-sandbox'])
    for w in [1280,1920,3840]:
        page = browser.new_page(viewport=dict(width=w,height=w*9//16))
        errors=[]
        history={}
        probes=[]
        page.on('pageerror', lambda error: errors.append(str(error)))
        def route(r):
            path=r.request.url.split('invalid/')[-1]
            if path in ('','catalog.json','direct.json','manrope.woff2') or path.startswith('art/'):
                r.fulfill(path=assets / (path or 'index.html'))
            elif path=='progress':
                r.fulfill(json=history)
            elif path=='providers':
                rows=json.loads((assets/'providers.json').read_text())
                for row in rows:
                    if row['name']=='ArrowTV':row['adapter']='ArrowTV'
                r.fulfill(json=rows)
            elif path=='sites':
                r.fulfill(json=['ArrowTV','Catflix','7Movies','LE MOVIE'])
            elif path.startswith(('check?','measure?')):
                probes.append(path)
                r.abort()
            else:
                r.abort()
        page.route('**/*',route)
        page.goto('https://movies.freedooom.invalid/')
        intercept="""() => {window.visits=[]; openSite=(...args)=>visits.push(args)}"""
        page.evaluate(intercept)
        page.wait_for_selector('.play')
        def keys(*seq):
            for key in seq:page.keyboard.press(key)
        def focus():
            return page.locator(':focus').inner_text()
        assert 'Play' in focus()
        keys('ArrowDown','ArrowRight','Enter')
        assert page.locator('aside h1').inner_text()=='Vikram'
        keys('ArrowRight','Enter')
        assert 'In my list' in focus()
        page.evaluate('goBack()')
        keys('ArrowUp','ArrowUp','ArrowRight','ArrowRight','Enter')
        assert focus()=='Telugu',focus()
        keys('Enter')
        page.wait_for_selector('text=Offline selection')
        assert page.locator('.grid button').count()==7
        page.evaluate('goBack()')
        assert focus()=='Telugu'
        page.evaluate('goBack()')
        assert page.locator('.hero').count()==1 and not page.locator('.grid').count()
        page.locator('header button',has_text='My list').click()
        assert page.locator('.poster').count()==1
        keys('Enter','Enter')
        assert page.evaluate('visits.length===1 && visits[0][0]==="Auto" && visits[0][2]==="Vikram"')
        page.evaluate('restoreSource()')
        assert 'Play Best' in focus()
        page.evaluate('goBack()')
        page.locator('header button',has_text='Search').click()
        page.locator('input').fill('Matrix')
        page.wait_for_selector('text=Search offline')
        assert page.locator('.poster').count()==1
        if w == 1920:
            # An entire batch can have no exact matches; later releases still exist.
            year = page.evaluate('new Date().getFullYear()')
            rows = ''.join(f'<tr><td><i>Film{i}</i></td></tr>' for i in range(13))
            page.route('**/releases?*', lambda r: r.fulfill(body=rows))
            def results(r):
                name = r.request.url.split('search=')[-1].split('.')[0]
                r.fulfill(json={'metas':[dict(name=name,id='tt1234567',
                    releaseInfo=year if name=='Film12' else year-1)]})
            page.route('**/search=Film*.json',results)
            page.locator('header button',has_text='Languages').click()
            page.get_by_role('button',name='Telugu',exact=True).click()
            more = page.get_by_role('button',name='Load more')
            more.wait_for(timeout=3000)
            more.click()
            page.get_by_role('button',name=f'Film12 {year}').wait_for(timeout=3000)
            assert page.locator('.grid button').count()==8
            assert not more.is_visible()
            page.evaluate('goBack();goBack()')
        else:
            page.evaluate('goBack()')
        page.locator('.hero .play').click()
        assert page.evaluate('visits[1]')==['Auto',579974,'RRR']
        page.evaluate('restoreSource(true)')
        assert focus()=='Auto' and 'could not load' in page.locator('aside small').inner_text()
        keys('ArrowRight','ArrowRight','ArrowRight','Enter')
        assert page.evaluate('visits[2]')==['7Movies',579974,'RRR']
        page.evaluate('restoreSource();goBack()')
        page.reload()
        page.wait_for_selector('.hero .play')
        page.evaluate(intercept)
        assert focus()=='Play on 7Movies'
        keys('Enter','ArrowRight','ArrowRight','Enter')
        assert focus()=='7Movies'
        page.evaluate('goBack()')
        assert focus()=='Change site'
        page.evaluate('goBack()')
        assert page.evaluate('visits')==[['7Movies',579974,'RRR']]
        # Leaving details before an IMDb lookup resolves must not launch a site.
        page.evaluate("""() => {
          const original=get
          get=()=>new Promise(resolve=>window.finish=()=>resolve({meta:{moviedb_id:603}}))
          openMovie({id:'tt0133093',name:'The Matrix'},true)
          goBack();finish();get=original
        }""")
        assert page.evaluate('visits.length')==1 and not probes
        page.locator('header button',has_text='Providers').click()
        page.locator('.entries button').first.wait_for()
        assert page.locator('.entries button').count()==12
        page.get_by_role('button',name='Next',exact=True).click()
        assert page.locator('.directory output').inner_text().startswith('13')
        page.get_by_placeholder('Find a site').fill('arrowtv.net')
        assert page.locator('.entries button').count()==1
        assert '18/18' in page.locator('.entries button').inner_text()
        page.get_by_placeholder('Find a site').fill('not-a-provider')
        assert 'No sites' in page.locator('.directory output').inner_text()
        page.reload()
        page.get_by_role('button',name='Sintel 2010').click()
        assert page.locator('aside .restart').is_hidden()
        page.evaluate('nativeProgress("tt1727587",127)')
        assert page.locator('aside .play').inner_text()=='Resume 2:07'
        history['tt1727587']=dict(seconds=127,updated=1)
        page.reload()
        page.locator('.watching button').click()
        assert page.locator('aside .restart').is_visible()
        page.evaluate('nativeProgress("tt1727587",141);goBack()')
        assert page.locator('.watching button:focus').count()==1
        keys('Enter')
        page.evaluate('nativeProgress("tt1727587",0);goBack()')
        assert page.locator('.watching').count()==0
        assert page.locator('.hero .play:focus').count()==1
        assert not errors,errors
        print(w,'passed')
        page.close()
    browser.close()
