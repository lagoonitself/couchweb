// Legacy bridge fixture only. Not packaged or injected in site playback.
(() => {
  if (window.freedooomMedia) return
  const video = () => Array.from(document.querySelectorAll('video')).sort((a,b) =>
    Number(b.duration > 900) - Number(a.duration > 900) ||
    b.clientWidth*b.clientHeight-a.clientWidth*a.clientHeight)[0]
  let attempted = false, clicked = false
  const valid = cmd => typeof cmd === 'string' &&
    /^(play|pause|toggle|forward|rewind|start|closeMenu|menu:(audio|subs|quality)|seek:\d{1,6}|(audio|subs|quality):\d{1,3})$/.test(cmd)
  // Some embedded players render their track lists only inside a settings dialog.
  const headings={quality:'Quality',audio:'Audio',subs:'Subtitles/CC'}
  const gear=()=>document.querySelector('button.tabbable svg path[d^="M9.671 4.136"]')?.closest('button')
  const settings=()=>document.querySelector('[role="alertdialog"],[role="dialog"]')
  let siteKey='', menuTimer, gearButton
  const buttons=()=>Array.from(settings()?.querySelectorAll('button:not([disabled])')||[])
    .filter(b=>b.textContent.trim() && b.getAttribute('aria-label')!=='Close')
  function closeMenu(){
    clearInterval(menuTimer)
    if(siteKey)settings()?.querySelector('button[aria-label="Close"]')?.click()
    siteKey=''
  }
  function openMenu(key,v){
    closeMenu()
    siteKey=key
    let tries=0, opened=false
    v.dispatchEvent(new MouseEvent('mousemove',{bubbles:true,clientX:100,clientY:100}))
    menuTimer=setInterval(()=>{
      if(++tries>15){clearInterval(menuTimer);return}
      if(!settings()){
        const trigger=gear()||gearButton
        if(!opened && trigger?.isConnected){trigger.click();opened=true}
        return
      }
      const entry=buttons().find(b=>b.textContent.startsWith(headings[key]))
      if(entry){
        clearInterval(menuTimer)
        if(buttons().some(b=>b.textContent.startsWith('Playback speed')))entry.click()
      }
    },100)
  }
  function siteOptions(v,command,tracks){
    if(v.id!=='video-element')return
    const current=gear()
    gearButton=current||gearButton
    tracks.siteMenu=!!gearButton
    tracks.wakeMenu=!!gearButton && !settings() && (!current || current.getBoundingClientRect().right<=0)
    if(command.startsWith('menu:'))openMenu(command.slice(5),v)
    if(command==='closeMenu')closeMenu()
    if(!siteKey)return
    const rows=buttons()
    if(rows[0]?.textContent.trim()!==headings[siteKey]||rows.length<2)return
    const options=rows.slice(1).filter(b=>b.textContent.trim()!=='Customize')
    const labels=options.map(b=>b.innerText.trim().replace(/\s+/g,' ').slice(0,55))
    tracks[siteKey]=labels.map((label,i)=>labels.indexOf(label)===labels.lastIndexOf(label)?label:
      label+' '+labels.slice(0,i+1).filter(s=>s===label).length)
    tracks[siteKey+'Index']=-1
    if(command.startsWith(siteKey+':')){
      options[Number(command.split(':')[1])]?.click()
      setTimeout(closeMenu,200)
    }
  }
  const label = (t,i) => String(t.label || t.name || t.language || t.lang || `Track ${i+1}`).slice(0,60)
  function options(v,command) {
    const [kind,n] = command.split(':')
    const index = Number(n)
    const hls = [v.hls,window.hls,window.plyr?.hls].find(h=>h?.media===v && Array.isArray(h.levels))
    const audio = Array.from(hls?.audioTracks?.length ? hls.audioTracks : v.audioTracks || [])
    const external = !!hls?.subtitleTracks?.length
    const subs = external ? hls.subtitleTracks : Array.from(v.textTracks||[]).filter(t=>['captions','subtitles'].includes(t.kind))
    const levels = hls?.levels || []
    if(kind==='audio' && audio[index]){
      if(hls?.audioTracks?.length)hls.audioTrack=index
      else audio.forEach((track,i)=>track.enabled=i===index)
    }
    if(kind==='subs' && index<=subs.length){
      if(external){hls.subtitleTrack=index-1;hls.subtitleDisplay=index>0}
      else subs.forEach((track,i)=>track.mode=i===index-1?'showing':'disabled')
    }
    if(kind==='quality' && levels.length && index<=levels.length)hls.currentLevel=index-1
    return {
      audio:audio.map(label),audioIndex:hls?.audioTracks?.length?hls.audioTrack:audio.findIndex(t=>t.enabled),
      subs:subs.length?['Off',...subs.map(label)]:[],
      subsIndex:external?hls.subtitleTrack+1:subs.findIndex(t=>t.mode==='showing')+1,
      quality:levels.length?['Auto',...levels.map(l=>l.height?l.height+'p':Math.round(l.bitrate/1000)+' kbps')]:[],
      qualityIndex:hls?.manualLevel>=0?hls.manualLevel+1:0
    }
  }
  const local = (command, start) => {
    const v = video()
    if (!v) {
      if (start && !clicked) {
        const play = Array.from(document.querySelectorAll('button')).find(b =>
          /^(watch now|play movie|play)$/i.test((b.innerText || b.getAttribute('aria-label') || '').trim()))
        if (play) { clicked = true; play.click() }
      }
      return {frames:document.querySelectorAll('iframe').length}
    }
    if(command.startsWith('seek:')){
      if(Number.isFinite(v.duration))v.currentTime=Math.min(v.duration,Number(command.slice(5)))
    } else if (command === 'play' || (command === 'toggle' && v.paused) ||
        (start && !attempted && v.paused && v.currentTime === 0 && !command)) {
      attempted = true
      v.play().catch(()=>{})
    } else if (command === 'pause' || command === 'toggle') {
      attempted = true
      v.pause()
    } else if (command === 'forward' || command === 'rewind') {
      if (Number.isFinite(v.duration)) v.currentTime = Math.max(0, Math.min(v.duration,v.currentTime+(command==='forward'?10:-10)))
    }
    let tracks={}
    try{
      tracks=options(v,siteKey?'':command)
      siteOptions(v,command,tracks)
    }catch{}
    return {time:v.currentTime,duration:v.duration,paused:v.paused,ended:v.ended,error:!!v.error,ready:v.readyState,
      height:v.videoHeight,width:v.videoWidth,...tracks}
  }

  // The parent never reads a cross-origin document. Players announce only
  // transport state, and receive only fixed playback commands from the top.
  if (window !== top) {
    window.freedooomMedia = local
    addEventListener('message', event => {
      if (event.source !== top || !event.data) return
      const cmd = event.data.freedooomControl
      if (valid(cmd))
        local(cmd === 'start' ? '' : cmd, cmd === 'start')
    })
    setInterval(() => {
      const state = local('',false)
      if ('time' in state) top.postMessage({freedooomState:state},'*')
    }, 600)
    return
  }
  let frame, lastTime=0, remote
  addEventListener('message', event => {
    const data = event.data && event.data.freedooomState
    if (!event.source || event.source===window || !data || !Number.isFinite(data.time)) return
    if (frame && frame!==event.source && Date.now()-lastTime<2000 &&
        !(data.duration > 900 && !(remote.duration > 900))) return
    frame=event.source
    lastTime=Date.now()
    remote={time:data.time,duration:Number(data.duration)||0,paused:!!data.paused,
      width:Number(data.width)||0,height:Number(data.height)||0,siteMenu:!!data.siteMenu,wakeMenu:!!data.wakeMenu,
      ended:!!data.ended,error:!!data.error,ready:Number(data.ready)||0}
    for(const key of ['audio','subs','quality']){
      if(!Array.isArray(data[key]))continue
      remote[key]=data[key].slice(0,100).map(s=>typeof s==='string'?s.slice(0,60):'')
      remote[key+'Index']=Number(data[key+'Index'])
    }
  })
  window.freedooomMedia = (command,start) => {
    if (frame && Date.now()-lastTime<2400 && (!video() || (remote.duration>900 && !(video().duration>900)))) {
      if(command || (start && remote.paused && remote.time===0))
        frame.postMessage({freedooomControl:command||'start'},'*')
      return remote
    }
    return local(command,start)
  }
})()
