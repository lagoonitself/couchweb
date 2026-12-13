// Move focus between the site's own controls. Never replace the video or menus.
(() => {
  if(window.freedooomRemote)return
  const controls='button,a[href],[role="button"],[role="option"],[role^="menuitem"],[role="switch"],'+
    '[role="radio"],[role="tab"],input[type="checkbox"],input[type="radio"],[tabindex="0"],'+
    '.art-control-setting,.art-setting-item,.jw-icon-settings,.jw-option,.vjs-menu-item'
  const menus='dialog[open],[role="dialog"],[role="alertdialog"],[role="menu"],[role="listbox"],'+
    '[aria-modal="true"],.player .panel,.player .menu,.lb-menu,.art-setting-panel.art-current,'+
    '.plyr__menu__container,.vjs-menu-content,.jw-settings-content,.shaka-settings-menu,'+
    '.shaka-overflow-menu,.vp-panel-body,.settings-panel,.quality-menu,.audio-menu,.subtitle-menu'
  function visible(b){
    if(!b.offsetWidth||!b.offsetHeight||b.matches(':disabled,[aria-disabled="true"]')||
      b.closest('[hidden],[inert],[aria-hidden="true"],[data-state="closed"],.shaka-hidden'))return false
    if(b.checkVisibility)return b.checkVisibility({checkOpacity:true,checkVisibilityCSS:true})
    for(let node=b;node;node=node.parentElement){
      const style=getComputedStyle(node)
      if(style.visibility==='hidden'||style.opacity==='0')return false
    }
    return true
  }
  const buttons=root=>Array.from(root.querySelectorAll(controls)).filter(visible)
  const label=b=>(b.getAttribute('aria-label')||b.title||b.getAttribute('data-tooltip')||
    b.innerText?.trim()||b.getAttribute('data-plyr')||'').trim().replace(/\s+/g,' ')
  const catflix=location.hostname==='catflix.mov'
  const video=()=>Array.from(document.querySelectorAll('video')).filter(visible)
    .sort((a,b)=>b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight)[0]
  const playerRoot=v=>v.closest('.video-js,.plyr,.art-video-player,.jwplayer,.shaka-video-container,.player,[data-player]')||document
  function sheet(){
    const close=buttons(document).find(b=>/^close$/i.test(label(b)))
    for(let node=close?.parentElement;node&&node!==document.body;node=node.parentElement){
      if(node.querySelector('video'))break
      const items=buttons(node)
      if(items.some(b=>/^back to home$/i.test(label(b))))break
      if(items.some(b=>b!==close&&label(b)&&(catflix||track(b))))return node
    }
  }
  function menu(){
    // A modal player can itself be a dialog. Only its inner sheet should
    // receive focus, never the playback toolbar underneath a fading panel.
    const panel=Array.from(document.querySelectorAll(menus)).reverse().find(b=>
      visible(b)&&!b.querySelector('video,iframe')&&buttons(b).length)
    if(!video())return panel
    return catflix?sheet()||panel:panel||sheet()
  }
  const patterns={
    Subtitles:/^(?:(?:open|select|closed) )?(?:subtitles?|captions?|cc)\b/i,
    Audio:/^(?:(?:select|change) )?(?:audio(?: tracks?)?|dub(?:bing)?|languages?)\b/i,
    Quality:/^(?:(?:video|hq|change) )?(?:quality|resolution)\b/i,
    Settings:/^(?:(?:playback|player|video|open|show|hide) )?settings?\b/i
  }
  const matches=(b,kind)=>patterns[kind].test(label(b))
  const track=b=>['Quality','Audio','Subtitles'].some(kind=>matches(b,kind))
  const combined=b=>/audio (?:&|and) (?:subtitles|captions)/i.test(label(b))
  let selected,timer,opener,toolbar
  function focus(b){
    if(!b)return
    const added=!b.hasAttribute('tabindex')&&b.tabIndex<0
    if(added)b.tabIndex=-1
    b.focus({preventScroll:true})
    if(document.activeElement!==b){
      if(added)b.removeAttribute('tabindex')
      return
    }
    if(b!==selected){
      selected=b
      const old=b.style.outline,offset=b.style.outlineOffset
      b.style.outline='3px solid #81f5c7'
      b.style.outlineOffset='-3px'
      b.addEventListener('blur',()=>{
        b.style.outline=old;b.style.outlineOffset=offset
        if(added)b.removeAttribute('tabindex')
        if(selected===b){
          selected=null
          if(window!==parent)setTimeout(()=>{if(!selected&&!menu())announce(false)},100)
        }
      },{once:true})
    }
    b.scrollIntoView({block:'nearest',inline:'nearest'})
    announce(true)
  }
  function first(list){
    return list.find(b=>label(b)&&!/^(?:close\b|back$)/i.test(label(b))&&
      !(catflix&&label(b)==='Music'))||list[0]
  }
  function move(list,key){
    const from=document.activeElement
    if(!list.includes(from))return focus(first(list))
    const a=from.getBoundingClientRect(),vertical=key==='ArrowUp'||key==='ArrowDown'
    const sign=key==='ArrowDown'||key==='ArrowRight'?1:-1
    let best,cost=Infinity
    for(const b of list){
      const r=b.getBoundingClientRect()
      const dx=r.left+r.width/2-a.left-a.width/2,dy=r.top+r.height/2-a.top-a.height/2
      const along=sign*(vertical?dy:dx),across=Math.abs(vertical?dx:dy)
      if(along<4)continue
      // Different label widths shift centers. Prefer the same row/column
      // before jumping diagonally to a closer button with a longer label.
      const aligned=vertical?r.left<a.right&&r.right>a.left:r.top<a.bottom&&r.bottom>a.top
      const distance=along+across*2+(aligned?0:Math.max(innerWidth,innerHeight))
      if(distance<cost){cost=distance;best=b}
    }
    focus(best||list[list.indexOf(from)+sign])
  }
  function trigger(v,kind){
    const root=playerRoot(v)
    const list=buttons(root)
    // The labeled layout hides its toolbar after a few seconds, but the
    // audio/subtitle and quality triggers remain mounted and can wake it.
    const labeled=root.querySelector(kind==='Quality'||kind==='Settings'?'#lbQuality':'#lbSubs')
    if(labeled?.offsetWidth&&!labeled.disabled)return labeled
    const gear=list.find(b=>matches(b,'Settings')||b.matches('.art-control-setting,.jw-icon-settings,.shaka-overflow-menu-button'))||
      list.find(b=>b.querySelector('path[d^="M9.671 4.136"],path[d^="M48.4,24.2c0-1"]'))
    if(kind==='Settings')return gear
    const direct=list.find(b=>matches(b,kind)&&!combined(b)&&!b.matches('[aria-pressed],.plyr__control[data-plyr="captions"]'))
    if(direct)return direct
    if(kind==='Subtitles'&&v.id==='video-element'){
      const cc=list.find(b=>b.querySelector('path[d^="M25.5,6H5.5A2."]'))
      if(cc)return cc
    }
    return (kind!=='Quality'&&list.find(combined))||gear
  }
  // Wait for animated sheets or lazy submenus without stealing later D-pad input.
  function follow(kind,previous){
    clearInterval(timer)
    let tries=0
    timer=setInterval(()=>{
      if(++tries>18){clearInterval(timer);return}
      const panel=menu()
      if(!panel)return
      const list=buttons(panel)
      if(!list.length||previous&&list.includes(previous))return
      if(catflix&&(list.some(b=>/^back to home$/i.test(label(b)))||
        list.every(b=>/^(?:music|close.*|)$/i.test(label(b)))))return
      const off=catflix&&list.some(b=>label(b)==='Subtitles')&&list.find(b=>label(b)==='Off')
      if(off){clearInterval(timer);focus(off);return}
      const entry=kind&&list.find(b=>matches(b,kind)&&!combined(b))
      if(entry&&!entry.matches('[aria-pressed],[role="switch"],[type="checkbox"]')&&
        list.some(b=>b!==entry&&track(b)&&!matches(b,kind))){
        focus(entry)
        previous=entry;kind=null;entry.click();return
      }
      clearInterval(timer)
      const column=kind&&Array.from(panel.querySelectorAll('.lb-col,.vp-panel-body .custom-vertical-scroll'))
        .find(c=>patterns[kind].test(label(c.matches('.lb-col')?c:c.parentElement)))
      const choice=first(list),index=list.indexOf(choice)
      const heading=catflix&&!list.some(b=>matches(b,'Audio'))&&/^(quality|subtitles)$/i.test(label(choice))
      focus((column&&first(buttons(column)))||entry||(heading&&list[index+1])||choice)
    },90)
  }
  function open(v,kind){
    v.dispatchEvent(new MouseEvent('mousemove',{bubbles:true,clientX:100,clientY:100}))
    let tries=0
    function attempt(){
      const button=trigger(v,kind)
      if(button){
        opener=button
        button.click()
        follow(kind==='Settings'?null:kind)
        return true
      }
      // Some players have a row of track buttons instead of a settings gear.
      const row=buttons(playerRoot(v)).filter(track)
      if(row.length){
        clearInterval(timer)
        toolbar=row;focus(first(row))
        return true
      }
      return false
    }
    if(attempt())return true
    clearInterval(timer)
    timer=setInterval(()=>{
      if(++tries>15||!v.isConnected){clearInterval(timer);return}
      attempt()
    },100)
    return catflix&&v.id==='video-element'?'wake':true
  }

  // Each frame inspects only its own DOM. Only forward menu requests to a
  // visible child reporting video, never arbitrary clicks, URLs or track data.
  const children=new WeakMap()
  const commands=['ArrowUp','ArrowDown','Audio','Subtitles','Quality','Close']
  function announce(open){
    if(window===parent)return
    parent.postMessage({freedooomPlayer:true,open},'*')
  }
  function child(){
    return Array.from(document.querySelectorAll('iframe')).filter(f=>visible(f)&&children.has(f.contentWindow)&&
      f.clientWidth>=200&&f.clientHeight>=110)
      .sort((a,b)=>b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight)[0]
  }
  addEventListener('message',e=>{
    if(!e.data)return
    if(e.source===parent&&window!==parent&&commands.includes(e.data.freedooomMenu)){
      const handled=window.freedooomRemote(e.data.freedooomMenu)
      if(!handled||e.data.freedooomMenu==='Close')announce(false)
    }else if(e.data.freedooomPlayer===true&&e.source&&
        Array.from(document.querySelectorAll('iframe')).some(f=>f.contentWindow===e.source)){
      children.set(e.source,e.data.open===true)
      announce(e.data.open===true)
    }
  })
  if(window!==parent){
    const ready=()=>{if(video())announce(!!selected&&visible(selected))}
    for(const event of ['DOMContentLoaded','load','loadstart','loadedmetadata','playing','resize'])
      addEventListener(event,ready,true)
    ready()
  }
  window.freedooomRemote=(key,repeat=false)=>{
    const panel=menu(),v=video()
    const frame=!panel&&commands.includes(key)&&child()
    if(frame&&(!v||frame.clientWidth*frame.clientHeight>v.clientWidth*v.clientHeight)){
      if(key==='Close'&&!children.get(frame.contentWindow))return false
      if(key==='Close')children.set(frame.contentWindow,false)
      else if(document.activeElement!==frame)frame.focus({preventScroll:true})
      if(!repeat||children.get(frame.contentWindow))frame.contentWindow.postMessage({freedooomMenu:key},'*')
      return true
    }
    if(key==='Close'){
      clearInterval(timer)
      if(!panel&&toolbar?.includes(selected)){
        selected.blur();toolbar=null;announce(false);return true
      }
      if(!panel||(!opener&&(!selected||!panel.contains(selected))))return false
      const close=buttons(panel).find(b=>/^close( overlay| menu| settings)?$/i.test(label(b)))
      if(close)close.click()
      else if(opener?.isConnected)opener.click()
      else return false
      opener=toolbar=null
      announce(false)
      return true
    }
    const active=document.activeElement
    if(active?.isContentEditable||active?.matches('textarea,select,input:not([type="checkbox"],[type="radio"])'))return
    if(!panel&&v&&['Audio','Subtitles','Quality'].includes(key))return open(v,key)
    const arrow=key.startsWith('Arrow'),ok=key==='Enter'
    if(!arrow&&!ok)return
    if(panel||toolbar?.includes(active)){
      const list=panel?buttons(panel):toolbar.filter(visible)
      if(!list.length)return
      clearInterval(timer)
      if(arrow)move(list,key)
      else if(list.includes(active)){
        if(!repeat){
          if(!panel){opener=active;toolbar=null}
          active.click()
          follow(null,active)
        }
      }else focus(first(list))
    }else{
      if(!v||!['ArrowDown','ArrowUp'].includes(key))return
      if(repeat)return true
      return open(v,key==='ArrowUp'?'Subtitles':'Settings')
    }
    return true
  }
  addEventListener('keydown',e=>{
    if(e.altKey||e.metaKey||e.ctrlKey||!window.freedooomRemote(e.key,e.repeat))return
    e.preventDefault()
    e.stopImmediatePropagation()
  },true)
})()
