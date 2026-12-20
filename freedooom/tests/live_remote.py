"""Optional live smoke test. Run after tests/run.sh. No user profile or sign-in."""
import asyncio
from pathlib import Path
import re
import shutil
import subprocess
import sys
from playwright.async_api import async_playwright, Error

root = Path(__file__).resolve().parents[1]
links = subprocess.check_output(['java', '-cp', str(root/'build/checks'),
    'com.freedooom.tv.Providers', '--links', '603', 'The Matrix'], text=True)


async def check(browser, limit, name, url):
    async with limit:
        ctx = await browser.new_context(viewport={'width': 960, 'height': 540},
                                        has_touch=True, accept_downloads=False)
        await ctx.add_init_script(path=root/'assets/site.js')
        page = await ctx.new_page()
        page.on('popup', lambda popup: popup.close())
        try:
            response = await page.goto(url, wait_until='domcontentloaded', timeout=15000)
            if not response or response.status >= 400:
                print(name, response.status if response else 'no response', flush=True)
                return
            play = page.get_by_role('button', name=re.compile(r'^(?:movie\s+)?(watch now|play movie|play)$', re.I))
            try:
                await play.first.click(timeout=2200)
            except Error:
                pass
            media = None
            for _ in range(18):
                for frame in page.frames:
                    try:
                        if await frame.evaluate("""() => [...document.querySelectorAll('video')].some(v=>
                            v.offsetWidth && v.offsetHeight && v.checkVisibility({checkOpacity:true,checkVisibilityCSS:true}))"""):
                            media = frame
                            break
                    except Error:
                        continue
                if media:
                    break
                await asyncio.sleep(.5)
            if not media:
                print(name, 'no visible video', (await page.title())[:50], flush=True)
                return
            await page.wait_for_timeout(2200)
            results = {}
            for command in ('ArrowDown', 'ArrowUp', 'Audio', 'Quality'):
                handled = await page.evaluate("key=>freedooomRemote(key)", command)
                if not handled:
                    results[command] = 'not handled'
                    break
                await page.wait_for_timeout(1200)
                results[command] = await media.evaluate("""() => {
                  const b=document.activeElement
                  if(!b?.style.outline || !b.checkVisibility({checkOpacity:true, checkVisibilityCSS:true}))
                    return 'no visible focus'
                  return (b.ariaLabel||b.title||b.innerText||b.className).trim().replace(/\\s+/g,' ').slice(0,40)
                }""")
                if not await page.evaluate("freedooomRemote('Close')"):
                    break
                await page.wait_for_timeout(500)
            print(name, 'embed' if media!=page.main_frame else 'top', results, flush=True)
            return any(v not in ('not handled', 'no visible focus') for v in results.values())
        except Error as exc:
            print(name, str(exc).splitlines()[0][:75], flush=True)
            return False
        finally:
            await ctx.close()


async def main():
    async with async_playwright() as pw:
        browser = await pw.chromium.launch(executable_path=shutil.which('chromium'), args=['--mute-audio'])
        limit = asyncio.Semaphore(3)
        outcomes = await asyncio.gather(*(check(browser, limit, *line.split('\t')) for line in links.splitlines()))
        await browser.close()
        if not any(outcomes):
            sys.exit(1)


asyncio.run(main())
