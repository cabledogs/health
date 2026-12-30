#!/usr/bin/env python3
"""Draws the app icon: a bowl of food inside three rings for carbs, fat and protein. Run from the project folder.

Writes the Android drawables and build/icon.svg, which the store pictures use. Shapes are in a 100 by 100 square, the part of the icon phones show.
"""
import math, os

RINGS = [(42, .80, '#FFC24B', '#FF8A1F'), (36.8, .64, '#FF6F96', '#FF2E63'), (31.6, .74, '#4DF0C0', '#13B5D8')]
WIDTH = 3.9
BOWL = (.67, 50, 50.5)  # size, and where its middle goes
# path, fill (one or two colors, top to bottom), top and bottom of the fade
def dot(x, y, rx, ry): return f'M{x-rx:g},{y:g}a{rx:g},{ry:g} 0 1 0 {2*rx:g},0a{rx:g},{ry:g} 0 1 0 {-2*rx:g},0z'
FOOD = [
    (dot(35, 41, 12, 12), ('#FF6B5E', '#D93A3A'), 29, 53),
    ('M35,29c2,-4 5,-5 8,-5c-1,4 -4,6 -8,5z', ('#57B65F',), 0, 0),
    ('M42,52c-3,-16 6,-28 18,-30c4,12 0,25 -9,32z', ('#7ED36B', '#3FA553'), 22, 54),
    (dot(66, 45, 13, 11), ('#FFFFFF',), 0, 0),
    (dot(66, 44, 5.8, 5.8), ('#FFD24A', '#FFAE1F'), 38, 50),
    ('M15,51h70c0,20 -14,33 -35,33s-35,-13 -35,-33z', ('#FFFFFF', '#DDE4F0'), 51, 84),
    ('M15.5,47.5h69a3.5,3.5 0 0 1 0,7h-69a3.5,3.5 0 0 1 0,-7z', ('#FFFFFF',), 0, 0)]
VEIN, PULSE = 'M57,25c-4,9 -7,17 -9,27', 'M27,67h12l5,-8l8,15l5,-7h16'

def arc(r, share):
    p = lambda a: (50 + r * math.sin(a), 50 - r * math.cos(a)); (x, y), (u, v) = p(0), p(2 * math.pi * share)
    return f'M{x:.2f},{y:.2f}A{r},{r} 0 {int(share > .5)} 1 {u:.2f},{v:.2f}'
def fade(kind, a, b, x1, y1, x2, y2): return f'<aapt:attr name="android:{kind}Color"><gradient android:type="linear" android:startX="{x1:g}" android:startY="{y1:g}" android:endX="{x2:g}" android:endY="{y2:g}" android:startColor="{a}" android:endColor="{b}" /></aapt:attr>'
def line(d, c, w, extra=''): return f'<path android:pathData="{d}" android:strokeColor="{c}" android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round"{extra} />'
def vector(body): return ('<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
    '    <!-- Made by tools/build_icon.py. -->\n    <group android:translateX="18" android:translateY="18" android:scaleX="0.72" android:scaleY="0.72">\n' + ''.join(f'        {l}\n' for l in body) + '    </group>\n</vector>\n')
s, cx, cy = BOWL
inside = f'<group android:translateX="{cx-50*s:g}" android:translateY="{cy-53*s:g}" android:scaleX="{s}" android:scaleY="{s}">'

color, mono, svg, defs = [], [], [], []
def stop(a, b, x1, y1, x2, y2):
    defs.append(f'<linearGradient id="i{len(defs)}" gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}"><stop stop-color="{a}"/><stop offset="1" stop-color="{b}"/></linearGradient>'); return f'url(#i{len(defs)-1})'
svg.append(f'<rect x="-30" y="-30" width="160" height="160" fill="{stop("#2A2E46", "#0C0E18", 0, 0, 100, 100)}"/>')
for r, share, a, b in RINGS:
    full = dot(50, 50, r, r); d = arc(r, share); box = (50 - r, 50 - r, 50 + r, 50 + r)
    color += [line(full, a, WIDTH, ' android:strokeAlpha="0.2"'), line(d, '', WIDTH).replace(' android:strokeColor=""', '').replace(' />', '>' + fade('stroke', a, b, *box) + '</path>')]
    mono += [line(full, '#FFFFFF', WIDTH, ' android:strokeAlpha="0.3"'), line(d, '#FFFFFF', WIDTH)]
    svg += [f'<path d="{full}" fill="none" stroke="{a}" stroke-width="{WIDTH}" opacity=".2"/>', f'<path d="{d}" fill="none" stroke="{stop(a, b, *box)}" stroke-width="{WIDTH}" stroke-linecap="round"/>']
color.append(inside); mono.append(inside); svg.append(f'<g transform="translate({cx-50*s:g} {cy-53*s:g}) scale({s})">')
for i, (d, c, t, b) in enumerate(FOOD):
    if len(c) == 1: color.append(f'<path android:pathData="{d}" android:fillColor="{c[0]}" />'); svg.append(f'<path d="{d}" fill="{c[0]}"/>')
    else: color.append(f'<path android:pathData="{d}">{fade("fill", *c, 50, t, 50, b)}</path>'); svg.append(f'<path d="{d}" fill="{stop(*c, 50, t, 50, b)}"/>')
    if i == 2: color.append(line(VEIN, '#D9F5C2', 1.6)); svg.append(f'<path d="{VEIN}" fill="none" stroke="#D9F5C2" stroke-width="1.6" stroke-linecap="round"/>')
color.append(line(PULSE, '#FF3D68', 4)); svg.append(f'<path d="{PULSE}" fill="none" stroke="#FF3D68" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/></g>')
# One color, for phones that tint icons: the bowl is an outline so the heartbeat shows.
mono += [line(dot(35, 38, 9, 9), '#FFFFFF', 4), line(FOOD[2][0].replace('M42,52', 'M44,45').replace('c-3,-16 6,-28 18,-30c4,12 0,25 -9,32z', 'c-1,-12 6,-21 15,-23c4,9 1,18 -5,23'), '#FFFFFF', 4), line('M66,45a7,7 0 0 1 12,0', '#FFFFFF', 4),
    line('M14,51h72', '#FFFFFF', 6), line('M18,54c1,18 14,28 32,28s31,-10 32,-28', '#FFFFFF', 5), line(PULSE, '#FFFFFF', 4)]
color.append('</group>'); mono.append('</group>')
D = 'app/src/main/res/drawable/'
open(D + 'ic_foreground.xml', 'w').write(vector(color)); open(D + 'ic_monochrome.xml', 'w').write(vector(mono))
os.makedirs('build', exist_ok=True); open('build/icon.svg', 'w').write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><defs>{"".join(defs)}</defs>{"".join(svg)}</svg>')
