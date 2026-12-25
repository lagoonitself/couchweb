from playwright.sync_api import sync_playwright
with sync_playwright() as pw:
    b=pw.chromium.launch(executable_path='/usr/bin/chromium'); p=b.new_page(viewport=dict(width=1200,height=630)); p.goto('http://127.0.0.1:8947/404.html')
    p.evaluate("()=>{document.querySelector('.still img').src='/room/d-on.webp';document.querySelector('.words').remove();const s=document.querySelector('.stage');s.style.minHeight=0;const d=document.createElement('div');d.style.cssText='position:absolute;left:0;right:0;bottom:44px;text-align:center;z-index:2;font-size:76px;font-weight:700;letter-spacing:-.03em;line-height:1';d.textContent='Lagoon Movies';s.append(d);document.querySelector('.still img').style.objectPosition='50% 50%'}")
    p.wait_for_timeout(900); p.screenshot(path=str(__import__('pathlib').Path(__file__).resolve().parents[2]/'site/share.png')); b.close()
