-- Freedooom player controls for mpv (desktop port of the TV PlayerControls).
-- Draws the controls with ASS, handles mouse and keyboard, and sends choices to the Freedooom engine
-- through script messages (the Electron shell relays them). Playback decisions stay in the engine.
local mp = require 'mp'
local utils = require 'mp.utils'
local assdraw = require 'mp.assdraw'

local overlay = mp.create_osd_overlay('ass-events')
local session = '0'
local title = ''
local st = {}                -- state from the engine (tracks, sources, flags)
local notice, notice_until = nil, 0
local loading = nil          -- {title,status,detail,hint} between sources
local menu = nil             -- {key, label, items, index, scroll, hover}
local mouse = { x = -1, y = -1, inside = false }
local last_move = 0
local hits = {}
local drag_seek = nil
local drag_seek_hit = nil
local hover_seek = nil
local spin = 0
local W, H = 1280, 720

local WHITE = 'FFFFFF'         -- also what has been played: Lagoon has no accent colour
local MUTED = 'A3A3A3'
local SURFACE = '161616'

local MENUS = {
  { key = 'audio', label = 'Audio' },
  { key = 'subs', label = 'Subtitles' },
  { key = 'quality', label = 'Quality' },
  { key = 'speed', label = 'Speed' },
  { key = 'fit', label = 'Fit' },
  { key = 'sources', label = 'Streams' },
}

local function now() return mp.get_time() end

local function send(...)
  mp.commandv('script-message', ...)
end

local function control(value)
  send('fd-control', session, value)
end

local function esc(s)
  s = tostring(s or '')
  s = s:gsub('\\', '\\\\'):gsub('{', '\\{'):gsub('}', '\\}'):gsub('\n', ' ')
  return s
end

local function fmt_time(t)
  if not t or t < 0 then t = 0 end
  t = math.floor(t + 0.5)
  local h = math.floor(t / 3600)
  local m = math.floor((t % 3600) / 60)
  local s = t % 60
  if h > 0 then return string.format('%d:%02d:%02d', h, m, s) end
  return string.format('%d:%02d', m, s)
end

-- UTF-8 aware length/truncation (LuaJIT has no utf8 library)
local function ulen(s)
  local n = 0
  for i = 1, #s do
    local b = s:byte(i)
    if b < 0x80 or b >= 0xC0 then n = n + 1 end
  end
  return n
end

local function truncate(s, n)
  s = tostring(s or '')
  if ulen(s) <= n then return s end
  local count = 0
  for i = 1, #s do
    local b = s:byte(i)
    if b < 0x80 or b >= 0xC0 then
      count = count + 1
      if count > n then return s:sub(1, i - 1) .. '…' end
    end
  end
  return s
end

-- ---------------------------------------------------------------- drawing helpers

local function rect(a, x1, y1, x2, y2, color, alpha, r)
  a:new_event()
  a:append(string.format('{\\an7\\pos(0,0)\\bord0\\shad0\\1c&H%s&\\1a&H%s&\\p1}', color, alpha or '00'))
  r = r or 0
  if r <= 0 then
    a:append(string.format('m %d %d l %d %d l %d %d l %d %d', x1, y1, x2, y1, x2, y2, x1, y2))
  else
    r = math.min(r, (x2 - x1) / 2, (y2 - y1) / 2)
    local k = r * 0.45 -- a true quarter circle
    a:append(string.format(
      'm %d %d l %d %d b %d %d %d %d %d %d l %d %d b %d %d %d %d %d %d l %d %d b %d %d %d %d %d %d l %d %d b %d %d %d %d %d %d',
      x1 + r, y1, x2 - r, y1, x2 - k, y1, x2, y1 + k, x2, y1 + r, x2, y2 - r, x2, y2 - k, x2 - k, y2, x2 - r, y2,
      x1 + r, y2, x1 + k, y2, x1, y2 - k, x1, y2 - r, x1, y1 + r, x1, y1 + k, x1 + k, y1, x1 + r, y1))
  end
  a:append('{\\p0}')
end

local function text(a, x, y, an, size, color, s, bold, alpha)
  a:new_event()
  a:append(string.format('{\\an%d\\pos(%d,%d)\\fnLagoon Sans\\fs%d\\bord0\\shad0\\1c&H%s&\\1a&H%s&\\b%d\\q2}%s',
    an, x, y, size, color, alpha or '00', bold and 1 or 0, esc(s)))
end

local function path(a, color, alpha, d)
  a:new_event()
  a:append(string.format('{\\an7\\pos(0,0)\\bord0\\shad0\\1c&H%s&\\1a&H%s&\\p1}%s{\\p0}', color, alpha or '00', d))
end

local function gradient(a, y1, y2, dark_at_top, max_alpha)
  local bands = 16
  for i = 0, bands - 1 do
    local t = i / bands
    local strength = dark_at_top and (1 - t) or t
    local alpha = math.floor(255 - (255 - max_alpha) * strength ^ 1.4)
    local ya = y1 + (y2 - y1) * i / bands
    local yb = y1 + (y2 - y1) * (i + 1) / bands + 1
    rect(a, 0, ya, W, yb, '000000', string.format('%02X', math.max(0, math.min(255, alpha))))
  end
end

local function hit(x1, y1, x2, y2, action, opts)
  hits[#hits + 1] = { x1 = x1, y1 = y1, x2 = x2, y2 = y2, action = action, opts = opts or {} }
end

local function inside(h, x, y)
  return x >= h.x1 and x <= h.x2 and y >= h.y1 and y <= h.y2
end

local function hovered(x1, y1, x2, y2)
  return mouse.inside and mouse.x >= x1 and mouse.x <= x2 and mouse.y >= y1 and mouse.y <= y2
end

-- ---------------------------------------------------------------- icons

local function icon_play(a, cx, cy, s, color)
  path(a, color, '00', string.format('m %d %d l %d %d l %d %d',
    cx - s * 0.36, cy - s * 0.5, cx + s * 0.5, cy, cx - s * 0.36, cy + s * 0.5))
end

local function icon_pause(a, cx, cy, s, color)
  local w = s * 0.26
  rect(a, cx - s * 0.42, cy - s * 0.48, cx - s * 0.42 + w, cy + s * 0.48, color, '00', 2)
  rect(a, cx + s * 0.42 - w, cy - s * 0.48, cx + s * 0.42, cy + s * 0.48, color, '00', 2)
end

local function icon_back(a, cx, cy, s, color)
  local t = s * 0.13
  path(a, color, '00', string.format('m %d %d l %d %d l %d %d l %d %d l %d %d l %d %d',
    cx + s * 0.18, cy - s * 0.5, cx + s * 0.18 + t, cy - s * 0.5 + t, cx - s * 0.2 + t, cy,
    cx + s * 0.18 + t, cy + s * 0.5 - t, cx + s * 0.18, cy + s * 0.5, cx - s * 0.32, cy))
end

local function icon_fullscreen(a, cx, cy, s, color, active)
  local h, t = s * 0.5, math.max(2, s * 0.11)
  local l = s * 0.32
  local corners = { { -1, -1 }, { 1, -1 }, { 1, 1 }, { -1, 1 } }
  for _, c in ipairs(corners) do
    local x, y = cx + c[1] * h, cy + c[2] * h
    if active then x, y = cx + c[1] * (h - l), cy + c[2] * (h - l) end
    local dx, dy = -c[1], -c[2]
    if active then dx, dy = c[1], c[2] end
    rect(a, math.min(x, x + dx * l), math.min(y, y + dy * t), math.max(x, x + dx * l), math.max(y, y + dy * t), color)
    rect(a, math.min(x, x + dx * t), math.min(y, y + dy * l), math.max(x, x + dx * t), math.max(y, y + dy * l), color)
  end
end

local function icon_volume(a, cx, cy, s, color, muted)
  path(a, color, '00', string.format('m %d %d l %d %d l %d %d l %d %d l %d %d l %d %d',
    cx - s * 0.5, cy - s * 0.18, cx - s * 0.22, cy - s * 0.18, cx + s * 0.08, cy - s * 0.46,
    cx + s * 0.08, cy + s * 0.46, cx - s * 0.22, cy + s * 0.18, cx - s * 0.5, cy + s * 0.18))
  if muted then
    local t = s * 0.07
    path(a, color, '00', string.format('m %d %d l %d %d l %d %d l %d %d',
      cx + s * 0.2, cy - s * 0.2 + t, cx + s * 0.2 + t, cy - s * 0.2, cx + s * 0.55, cy + s * 0.2 - t, cx + s * 0.55 - t, cy + s * 0.2))
    path(a, color, '00', string.format('m %d %d l %d %d l %d %d l %d %d',
      cx + s * 0.55 - t, cy - s * 0.2, cx + s * 0.55, cy - s * 0.2 + t, cx + s * 0.2 + t, cy + s * 0.2, cx + s * 0.2, cy + s * 0.2 - t))
  else
    rect(a, cx + s * 0.2, cy - s * 0.14, cx + s * 0.28, cy + s * 0.14, color, '00', 1)
    rect(a, cx + s * 0.38, cy - s * 0.28, cx + s * 0.46, cy + s * 0.28, color, '00', 1)
  end
end

local function icon_check(a, cx, cy, s, color)
  local t = s * 0.16
  path(a, color, '00', string.format('m %d %d l %d %d l %d %d l %d %d l %d %d l %d %d',
    cx - s * 0.5, cy, cx - s * 0.5 + t, cy - t, cx - s * 0.15, cy + s * 0.32,
    cx + s * 0.5 - t, cy - s * 0.42, cx + s * 0.5, cy - s * 0.42 + t, cx - s * 0.15, cy + s * 0.32 + t * 1.4))
end

local function spinner(a, cx, cy, r, color)
  local pts = {}
  local thick = r * 0.2
  local steps = 20
  local sweep = math.pi * 1.4
  for i = 0, steps do
    local ang = -math.pi / 2 + sweep * i / steps
    pts[#pts + 1] = string.format('%d %d', cx + math.cos(ang) * r, cy + math.sin(ang) * r)
  end
  for i = steps, 0, -1 do
    local ang = -math.pi / 2 + sweep * i / steps
    pts[#pts + 1] = string.format('%d %d', cx + math.cos(ang) * (r - thick), cy + math.sin(ang) * (r - thick))
  end
  a:new_event()
  a:append(string.format('{\\an7\\pos(0,0)\\org(%d,%d)\\frz%d\\bord0\\shad0\\1c&H%s&\\p1}m %s l %s{\\p0}',
    cx, cy, -spin, color, pts[1], table.concat(pts, ' l ', 2)))
end

-- ---------------------------------------------------------------- state

local function menu_items(key)
  local items = st[key]
  if type(items) ~= 'table' then return {} end
  return items
end

local function menu_selected(key)
  local idx = st[key .. 'Index']
  if type(idx) ~= 'number' then return -1 end
  return idx
end

local function controls_visible()
  if loading then return false end
  if menu or drag_seek then return true end
  if session == '0' then return false end
  if st.paused or st.ended then return true end
  if (st.width or 0) == 0 then return true end
  return mouse.inside and (now() - last_move) < 2.6
end

local function open_menu(key, label)
  local items = menu_items(key)
  if #items == 0 then
    notice = (label or key) .. ': nothing to choose on this stream'
    notice_until = now() + 2.5
    return
  end
  local sel = menu_selected(key)
  menu = { key = key, label = label, index = math.max(0, sel), scroll = 0, hover = -1 }
  local visible = 9
  if menu.index >= visible then menu.scroll = menu.index - visible + 1 end
end

local function choose(key, i)
  menu = nil
  control(key .. ':' .. tostring(i))
end

-- ---------------------------------------------------------------- render

local render_timer

local function render()
  local w, h = mp.get_osd_size()
  if not w or w <= 0 then return end
  W, H = w, h
  local s = math.min(H / 1080, W / 1480)
  local a = assdraw.ass_new()
  hits = {}

  if loading then
    rect(a, 0, 0, W, H, '000000', '00')
    local cy = H * 0.42
    spinner(a, W / 2, cy - 110 * s, 34 * s, WHITE)
    text(a, W / 2, cy, 5, 46 * s, WHITE, truncate(loading.title or '', 60), true)
    text(a, W / 2, cy + 62 * s, 5, 30 * s, 'FFFFFF', truncate(loading.status or '', 90), false)
    text(a, W / 2, cy + 108 * s, 5, 24 * s, MUTED, truncate(loading.detail or '', 110), false)
    text(a, W / 2, H - 90 * s, 5, 24 * s, MUTED, loading.hint or 'Esc to cancel', false)
    overlay.res_x, overlay.res_y = W, H
    overlay.data = a.text
    overlay:update()
    return
  end

  local show = controls_visible()
  local pos = mp.get_property_number('time-pos') or 0
  local dur = mp.get_property_number('duration') or (st.duration or 0)

  if show then
    -- top bar: back + title
    gradient(a, 0, 200 * s, true, 0x30)
    local bx, by, br = 64 * s, 62 * s, 30 * s
    local bh = hovered(bx - br, by - br, bx + br, by + br)
    rect(a, bx - br, by - br, bx + br, by + br, bh and 'FFFFFF' or '000000', bh and '00' or '70', br)
    icon_back(a, bx, by, 26 * s, bh and '000000' or WHITE)
    hit(bx - br, by - br, bx + br, by + br, function() send('fd-back', session) end)
    text(a, bx + br + 22 * s, by, 4, 32 * s, WHITE, truncate(st.title or title, 80), true)
    local tag = st.qualityTag or ''
    local aud = st.activeAudio or ''
    local meta = tag
    if aud ~= '' then meta = (meta ~= '' and (meta .. '  ·  ') or '') .. aud end
    if meta ~= '' then text(a, W - 64 * s, by, 6, 24 * s, MUTED, meta, false) end

    -- bottom gradient
    gradient(a, H - 300 * s, H, false, 0x18)

    -- seek bar
    local sx1, sx2 = 64 * s, W - 64 * s
    local sy = H - 148 * s
    local seekable = st.seekable
    local bar_hover = hovered(sx1, sy - 18 * s, sx2, sy + 18 * s)
    local th = (bar_hover or drag_seek) and 8 * s or 5 * s
    rect(a, sx1, sy - th / 2, sx2, sy + th / 2, 'FFFFFF', 'B0', th / 2)
    if dur > 0 then
      local cache = mp.get_property_number('demuxer-cache-time') or pos
      local cfrac = math.max(0, math.min(1, cache / dur))
      if cfrac > 0 then rect(a, sx1, sy - th / 2, sx1 + (sx2 - sx1) * cfrac, sy + th / 2, 'FFFFFF', '90', th / 2) end
      local shown = drag_seek or pos
      local frac = math.max(0, math.min(1, shown / dur))
      local px = sx1 + (sx2 - sx1) * frac
      if frac > 0 then rect(a, sx1, sy - th / 2, px, sy + th / 2, WHITE, '00', th / 2) end
      local kr = (bar_hover or drag_seek) and 11 * s or 7 * s
      rect(a, px - kr, sy - kr, px + kr, sy + kr, WHITE, '00', kr)
      if seekable then
        hit(sx1, sy - 22 * s, sx2, sy + 22 * s, nil, { seekbar = { x1 = sx1, x2 = sx2, dur = dur } })
      end
      if (bar_hover or drag_seek) and seekable then
        local hx = drag_seek and px or math.max(sx1, math.min(sx2, mouse.x))
        local ht = drag_seek or (dur * (hx - sx1) / (sx2 - sx1))
        hover_seek = ht
        local bw = 96 * s
        rect(a, hx - bw / 2, sy - 64 * s, hx + bw / 2, sy - 24 * s, SURFACE, '10', 8 * s)
        text(a, hx, sy - 44 * s, 5, 24 * s, WHITE, fmt_time(ht), true)
      else
        hover_seek = nil
      end
      text(a, sx1, sy + 34 * s, 4, 24 * s, 'FFFFFF', fmt_time(drag_seek or pos), false)
      text(a, sx2, sy + 34 * s, 6, 24 * s, MUTED, '-' .. fmt_time(dur - (drag_seek or pos)), false)
    end

    -- button row
    local ry = H - 62 * s
    local x = 64 * s
    local function round_button(cx, r, draw, action, accent)
      local hv = hovered(cx - r, ry - r, cx + r, ry + r)
      if hv or accent then rect(a, cx - r, ry - r, cx + r, ry + r, hv and 'FFFFFF' or 'FFFFFF', hv and '00' or 'D8', r) end
      draw(cx, ry, hv and '000000' or WHITE)
      hit(cx - r, ry - r, cx + r, ry + r, action)
    end
    local pr = 30 * s
    round_button(x + pr, pr, function(cx, cy, c)
      if st.paused then icon_play(a, cx + 2 * s, cy, 26 * s, c) else icon_pause(a, cx, cy, 24 * s, c) end
    end, function() control('toggle') end)
    x = x + pr * 2 + 18 * s
    local sr = 26 * s
    round_button(x + sr, sr, function(cx, cy, c) text(a, cx, cy, 5, 21 * s, c, '−10', true) end,
      function() control('rewind') end)
    x = x + sr * 2 + 10 * s
    round_button(x + sr, sr, function(cx, cy, c) text(a, cx, cy, 5, 21 * s, c, '+10', true) end,
      function() control('forward') end)
    x = x + sr * 2 + 18 * s
    local muted = mp.get_property_bool('mute')
    local vol = mp.get_property_number('volume') or 100
    round_button(x + sr, sr, function(cx, cy, c) icon_volume(a, cx, cy, 26 * s, c, muted) end,
      function() mp.commandv('cycle', 'mute'); render() end)

    text(a, x + sr * 2 + 10 * s, ry, 4, 22 * s, MUTED, muted and 'Muted' or string.format('%d%%', vol), false)

    -- right side: menus + fullscreen
    local fx = W - 64 * s - sr
    local fs = mp.get_property_bool('fullscreen')
    round_button(fx, sr, function(cx, cy, c) icon_fullscreen(a, cx, cy, 24 * s, c, fs) end,
      function() mp.commandv('cycle', 'fullscreen') end)
    local rx = fx - sr - 16 * s
    for i = #MENUS, 1, -1 do
      local m = MENUS[i]
      local label = m.label
      local bw = (#label * 13.5 + 40) * s
      local x1, x2 = rx - bw, rx
      local hv = hovered(x1, ry - 24 * s, x2, ry + 24 * s)
      local open = menu and menu.key == m.key
      local enabled = #menu_items(m.key) > 0
      if hv or open then rect(a, x1, ry - 24 * s, x2, ry + 24 * s, 'FFFFFF', '00', 24 * s)
      else rect(a, x1, ry - 24 * s, x2, ry + 24 * s, 'FFFFFF', 'E6', 24 * s) end
      text(a, (x1 + x2) / 2, ry, 5, 23 * s, (hv or open) and '000000' or (enabled and WHITE or MUTED), label, true)
      local key, lbl = m.key, m.label
      hit(x1, ry - 24 * s, x2, ry + 24 * s, function()
        if menu and menu.key == key then menu = nil else open_menu(key, lbl) end
      end, { menu_anchor = x2 })
      m.anchor = x2
      rx = x1 - 10 * s
    end
  end

  -- buffering spinner
  if session ~= '0' and (st.buffering or (st.width or 0) == 0) and not st.ended then
    spinner(a, W / 2, H / 2, 40 * s, WHITE)
  end

  -- up next card
  if type(st.next) == 'table' then
    local cw, ch = 620 * s, 150 * s
    local x2, y2 = W - 64 * s, H - (show and 230 or 64) * s
    local x1, y1 = x2 - cw, y2 - ch
    rect(a, x1, y1, x2, y2, 'FFFFFF', '00', 18 * s)
    text(a, x1 + 28 * s, y1 + 38 * s, 4, 22 * s, '5E5E5E', 'UP NEXT  ·  PLAYING IN ' .. tostring(st.next.seconds or '') .. 's', true)
    text(a, x1 + 28 * s, y1 + 76 * s, 4, 30 * s, '000000', truncate(st.next.label or '', 34), true)
    local by1, by2 = y2 - 52 * s, y2 - 16 * s
    local px1, px2 = x2 - 330 * s, x2 - 178 * s
    local ph = hovered(px1, by1, px2, by2)
    rect(a, px1, by1, px2, by2, ph and '333333' or '000000', '00', 18 * s)
    text(a, (px1 + px2) / 2, (by1 + by2) / 2, 5, 22 * s, WHITE, 'Play now', true)
    hit(px1, by1, px2, by2, function() send('fd-next-now', session) end)
    local cx1, cx2 = x2 - 166 * s, x2 - 24 * s
    local chh = hovered(cx1, by1, cx2, by2)
    rect(a, cx1, by1, cx2, by2, chh and 'D0D0D0' or 'ECECEC', '00', 18 * s)
    text(a, (cx1 + cx2) / 2, (by1 + by2) / 2, 5, 22 * s, '000000', 'Cancel', true)
    hit(cx1, by1, cx2, by2, function() send('fd-next-cancel', session) end)
  end

  -- notice banner
  if notice and now() < notice_until then
    local len = ulen(notice)
    local nw = math.min(W - 120 * s, (len * 12.5 + 70) * s)
    local ny = (show and 132 or 40) * s
    rect(a, W / 2 - nw / 2, ny, W / 2 + nw / 2, ny + 54 * s, '161616', '14', 27 * s)
    text(a, W / 2, ny + 27 * s, 5, 23 * s, WHITE, notice, true)
  elseif notice then
    notice = nil
  end

  -- menu panel
  if menu then
    local items = menu_items(menu.key)
    local sel = menu_selected(menu.key)
    local visible = math.min(#items, 9)
    local rowh = 54 * s
    local pw = 560 * s
    local anchor
    for _, m in ipairs(MENUS) do if m.key == menu.key then anchor = m.anchor end end
    anchor = anchor or (W - 64 * s)
    local x2 = math.min(W - 24 * s, anchor)
    local x1 = x2 - pw
    local y2 = H - 104 * s
    local y1 = y2 - visible * rowh - 70 * s
    rect(a, x1, y1, x2, y2, SURFACE, '08', 16 * s)
    text(a, x1 + 26 * s, y1 + 36 * s, 4, 22 * s, MUTED, string.upper(menu.label or menu.key), true)
    text(a, x2 - 26 * s, y1 + 36 * s, 6, 20 * s, MUTED, string.format('%d / %d', menu.index + 1, #items), false)
    hit(x1, y1, x2, y2, nil, { menu_panel = true })
    for row = 0, visible - 1 do
      local i = row + menu.scroll
      if i >= #items then break end
      local ry1 = y1 + 62 * s + row * rowh
      local ry2 = ry1 + rowh - 4 * s
      local hv = hovered(x1 + 8 * s, ry1, x2 - 8 * s, ry2)
      if hv and menu.mouse then menu.index = i end
      local focus = (i == menu.index)
      if focus then rect(a, x1 + 8 * s, ry1, x2 - 8 * s, ry2, 'FFFFFF', '00', 10 * s) end
      text(a, x1 + 28 * s, (ry1 + ry2) / 2, 4, 24 * s, focus and '000000' or 'FFFFFF', truncate(items[i + 1], 40), i == sel)
      if i == sel then icon_check(a, x2 - 42 * s, (ry1 + ry2) / 2, 22 * s, focus and '000000' or WHITE) end
      local key, idx = menu.key, i
      hit(x1 + 8 * s, ry1, x2 - 8 * s, ry2, function() choose(key, idx) end)
    end
  end

  overlay.res_x, overlay.res_y = W, H
  overlay.data = a.text
  overlay:update()
end

local function schedule()
  local busy = loading or drag_seek or (session ~= '0' and (st.buffering or (st.width or 0) == 0))
  local period = busy and 0.05 or (controls_visible() and 0.25 or 0.5)
  if render_timer then render_timer:kill() end
  render_timer = mp.add_timeout(period, function()
    spin = (spin + 14) % 360
    render()
    schedule()
  end)
end

-- ---------------------------------------------------------------- input

local function topmost_hit(x, y)
  for i = #hits, 1, -1 do
    if inside(hits[i], x, y) then return hits[i] end
  end
  return nil
end

local function seek_from_x(hb, x)
  local sb = hb.opts.seekbar
  local frac = math.max(0, math.min(1, (x - sb.x1) / (sb.x2 - sb.x1)))
  return frac * sb.dur
end

mp.observe_property('mouse-pos', 'native', function(_, m)
  if not m then return end
  local moved = math.abs((m.x or 0) - mouse.x) + math.abs((m.y or 0) - mouse.y) > 1
  mouse.x, mouse.y, mouse.inside = m.x or -1, m.y or -1, m.hover ~= false
  if moved then
    last_move = now()
    if menu then menu.mouse = true end
  end
  if drag_seek then
    local hb = drag_seek_hit
    if hb then drag_seek = seek_from_x(hb, mouse.x) end
  end
  render()
end)

mp.add_forced_key_binding('MBTN_LEFT', 'fd-click', function(e)
  if e.event == 'down' then
    last_move = now()
    render()
    local hb = topmost_hit(mouse.x, mouse.y)
    if hb and hb.opts.seekbar then
      drag_seek_hit = hb
      drag_seek = seek_from_x(hb, mouse.x)
      render()
    end
  elseif e.event == 'up' then
    if drag_seek then
      local target = drag_seek
      drag_seek, drag_seek_hit = nil, nil
      control('seek:' .. tostring(math.floor(target + 0.5)))
      render()
      return
    end
    local hb = topmost_hit(mouse.x, mouse.y)
    if hb and hb.action then
      hb.action()
    elseif menu and not (hb and hb.opts.menu_panel) then
      menu = nil
    elseif not hb and not loading and session ~= '0' and controls_visible() == false then
      last_move = now()
    end
    render()
  end
end, { complex = true })

mp.add_forced_key_binding('MBTN_LEFT_DBL', 'fd-dblclick', function()
  local hb = topmost_hit(mouse.x, mouse.y)
  if not hb and not menu and not loading then mp.commandv('cycle', 'fullscreen') end
end)

local function wheel(dir)
  if menu then
    local items = menu_items(menu.key)
    local visible = math.min(#items, 9)
    menu.scroll = math.max(0, math.min(#items - visible, menu.scroll + dir))
  else
    mp.commandv('add', 'volume', tostring(-dir * 5))
    last_move = now()
  end
  render()
end
mp.add_forced_key_binding('WHEEL_UP', 'fd-wheel-up', function() wheel(-1) end)
mp.add_forced_key_binding('WHEEL_DOWN', 'fd-wheel-down', function() wheel(1) end)

local function menu_move(d)
  local items = menu_items(menu.key)
  if #items == 0 then return end
  menu.mouse = false
  menu.index = (menu.index + d) % #items
  local visible = math.min(#items, 9)
  if menu.index < menu.scroll then menu.scroll = menu.index end
  if menu.index >= menu.scroll + visible then menu.scroll = menu.index - visible + 1 end
end

local function key(name, fn, opts)
  mp.add_forced_key_binding(name, 'fd-key-' .. name, function()
    last_move = now()
    fn()
    render()
  end, opts)
end

local function enter()
  if loading then send('fd-ok', session) return end
  if menu then choose(menu.key, menu.index) return end
  if type(st.next) == 'table' then send('fd-next-now', session) return end
  control('toggle')
end

local function back()
  if menu then menu = nil return end
  send('fd-back', session)
end

key('SPACE', function()
  if loading then return end
  if menu then choose(menu.key, menu.index) return end
  if type(st.next) == 'table' then send('fd-next-now', session) return end
  control('toggle')
end)
key('ENTER', enter)
key('KP_ENTER', enter)
key('ESC', back)
key('BS', back)
key('MBTN_BACK', back)
key('CLOSE_WIN', function() menu = nil; send('fd-back', session) end)
key('LEFT', function() if not menu and not loading then control('rewind') end end, { repeatable = true })
key('RIGHT', function() if not menu and not loading then control('forward') end end, { repeatable = true })
key('UP', function()
  if menu then menu_move(-1) elseif not loading then mp.commandv('add', 'volume', '5') end
end, { repeatable = true })
key('DOWN', function()
  if menu then menu_move(1) elseif not loading then mp.commandv('add', 'volume', '-5') end
end, { repeatable = true })
key('f', function() mp.commandv('cycle', 'fullscreen') end)
key('F', function() mp.commandv('cycle', 'fullscreen') end)
key('F11', function() mp.commandv('cycle', 'fullscreen') end)
key('Meta+f', function() mp.commandv('cycle', 'fullscreen') end)
key('Meta+w', function() menu = nil; send('fd-back', session) end)
key('m', function() mp.commandv('cycle', 'mute') end)
key('a', function() if menu and menu.key == 'audio' then menu = nil else open_menu('audio', 'Audio') end end)
key('s', function() if menu and menu.key == 'subs' then menu = nil else open_menu('subs', 'Subtitles') end end)
key('PLAYPAUSE', function() control('toggle') end)
key('PLAY', function() control('play') end)
key('PAUSE', function() control('pause') end)
key('FORWARD', function() control('forward') end)
key('REWIND', function() control('rewind') end)

-- ---------------------------------------------------------------- engine messages

mp.register_script_message('fd-session', function(id, t)
  session = id or '0'
  title = t or ''
  st = {}
  menu = nil
  drag_seek = nil
  notice = nil
  if session ~= '0' then loading = nil end
  last_move = now()
  render()
end)

mp.register_script_message('fd-state', function(json)
  local parsed = utils.parse_json(json or '')
  if type(parsed) == 'table' then
    st = parsed
    if menu and #menu_items(menu.key) == 0 then menu = nil end
  end
  render()
end)

mp.register_script_message('fd-notice', function(msg, ms)
  notice = msg
  notice_until = now() + (tonumber(ms) or 6000) / 1000
  render()
end)

mp.register_script_message('fd-loading', function(json)
  local parsed = utils.parse_json(json or '')
  if type(parsed) == 'table' and (parsed.status or parsed.title) then loading = parsed else loading = nil end
  render()
end)

mp.observe_property('osd-dimensions', 'native', function() render() end)
mp.observe_property('fullscreen', 'bool', function() render() end)
mp.observe_property('pause', 'bool', function() render() end)
schedule()
