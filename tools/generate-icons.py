#!/usr/bin/env python3
"""Telefer icon generator.

Every icon of the app is described once, here, as shapes in a 24x24 grid.
The script rasterises them (4x4 supersampling, antialiased) and writes real
PNG files for all screen densities, so the app ships bitmaps instead of
vector drawables:

    app/src/main/res/drawable-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/<name>.png

Run:  python3 tools/generate-icons.py
"""
import math
import os
import struct
import zlib

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
RES = os.path.join(ROOT, 'app', 'src', 'main', 'res')
BUCKETS = [('mdpi', 24), ('hdpi', 36), ('xhdpi', 48), ('xxhdpi', 72), ('xxxhdpi', 96)]
SS = 4  # supersampling factor per axis

WHITE = (255, 255, 255)


# ---------------------------------------------------------------- geometry
def circle_poly(cx, cy, r, n=72):
  return [(cx + r * math.cos(2 * math.pi * i / n), cy + r * math.sin(2 * math.pi * i / n)) for i in range(n)]


def rrect_poly(x, y, w, h, r, n=8):
  r = min(r, w / 2, h / 2)
  pts = []
  corners = [(x + w - r, y + r, -90), (x + w - r, y + h - r, 0), (x + r, y + h - r, 90), (x + r, y + r, 180)]
  for cx, cy, a0 in corners:
    for i in range(n + 1):
      a = math.radians(a0 + 90 * i / n)
      pts.append((cx + r * math.cos(a), cy + r * math.sin(a)))
  return pts


def thick_line(x1, y1, x2, y2, w):
  dx, dy = x2 - x1, y2 - y1
  ln = math.hypot(dx, dy) or 1e-6
  nx, ny = -dy / ln * w / 2, dx / ln * w / 2
  return [[(x1 + nx, y1 + ny), (x2 + nx, y2 + ny), (x2 - nx, y2 - ny), (x1 - nx, y1 - ny)]]


def polyline(points, w):
  out = []
  for i in range(len(points) - 1):
    out += thick_line(*points[i], *points[i + 1], w)
  for p in points:
    out.append(circle_poly(p[0], p[1], w / 2, 24))
  return out


def arc_pts(cx, cy, r, a0, a1, n=40):
  return [(cx + r * math.cos(math.radians(a0 + (a1 - a0) * i / n)),
           cy + r * math.sin(math.radians(a0 + (a1 - a0) * i / n))) for i in range(n + 1)]


def point_in_poly(p, poly):
  x, y = p
  inside = False
  j = len(poly) - 1
  for i in range(len(poly)):
    xi, yi = poly[i]
    xj, yj = poly[j]
    if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi + 1e-12) + xi:
      inside = not inside
    j = i
  return inside


# ---------------------------------------------------------------- canvas
class Canvas:
  def __init__(self, size):
    self.n = size
    self.px = [0.0] * (size * size)

  def _blend(self, polys, alpha, erase=False):
    n = self.n
    for poly in polys:
      xs = [p[0] for p in poly]
      ys = [p[1] for p in poly]
      x0 = max(0, int(math.floor(min(xs))))
      x1 = min(n - 1, int(math.ceil(max(xs))))
      y0 = max(0, int(math.floor(min(ys))))
      y1 = min(n - 1, int(math.ceil(max(ys))))
      for py in range(y0, y1 + 1):
        for pxi in range(x0, x1 + 1):
          hits = 0
          for sy in range(SS):
            for sx in range(SS):
              q = (pxi + (sx + 0.5) / SS, py + (sy + 0.5) / SS)
              if point_in_poly(q, poly):
                hits += 1
          if hits:
            cov = hits / (SS * SS) * alpha
            i = py * n + pxi
            self.px[i] = self.px[i] * (1 - cov) if erase else max(self.px[i], cov)

  def fill(self, polys, alpha=1.0):
    self._blend(polys, alpha)

  def erase(self, polys):
    self._blend(polys, 1.0, erase=True)

  def png(self, rgb=WHITE):
    n = self.n
    raw = bytearray()
    for y in range(n):
      raw.append(0)
      for x in range(n):
        a = int(round(min(1.0, max(0.0, self.px[y * n + x])) * 255))
        raw += bytes((rgb[0], rgb[1], rgb[2], a))
    return raw


def write_png(path, raw, size):
  def chunk(tag, data):
    c = struct.pack('>I', len(data)) + tag + data
    return c + struct.pack('>I', zlib.crc32(tag + data) & 0xFFFFFFFF)

  ihdr = struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)
  with open(path, 'wb') as f:
    f.write(b'\x89PNG\r\n\x1a\n')
    f.write(chunk(b'IHDR', ihdr))
    f.write(chunk(b'IDAT', zlib.compress(bytes(raw), 9)))
    f.write(chunk(b'IEND', b''))


# ---------------------------------------------------------------- icons
# Each icon: function(canvas, k) operating in a 24x24 grid scaled by k.
def ic_search(c, k):
  c.fill(polyline([(4.5 * k, 4.5 * k)], 0))  # noop guard
  c.fill([circle_poly(10.5 * k, 10.5 * k, 6.4 * k)])
  c.erase([circle_poly(10.5 * k, 10.5 * k, 4.4 * k)])
  c.fill(polyline([(15 * k, 15 * k), (20.5 * k, 20.5 * k)], 2.2 * k))


def ic_more(c, k):
  for y in (5.6, 12.0, 18.4):
    c.fill([circle_poly(12 * k, y * k, 1.9 * k)])


def ic_add(c, k):
  c.fill([rrect_poly(10.6 * k, 4 * k, 2.8 * k, 16 * k, 1.3 * k)])
  c.fill([rrect_poly(4 * k, 10.6 * k, 16 * k, 2.8 * k, 1.3 * k)])


def ic_chats(c, k):
  c.fill([rrect_poly(2.5 * k, 3.5 * k, 19 * k, 14.5 * k, 4 * k)])
  c.fill([[(7 * k, 15.5 * k), (7 * k, 22 * k), (13 * k, 17 * k)]])


def bubble_outline(c, k, x=2.5, y=3.5, w=19.0, h=16.0, r=4.0, t=1.9):
  c.fill([rrect_poly(x * k, y * k, w * k, h * k, r * k)])
  c.erase([rrect_poly((x + t) * k, (y + t) * k, (w - 2 * t) * k, (h - 2 * t + r) * k, max(0.5, (r - t)) * k)])


def ic_contacts(c, k):
  c.fill([circle_poly(12 * k, 7.2 * k, 4.2 * k)])
  c.fill([rrect_poly(3.4 * k, 13.4 * k, 17.2 * k, 7.6 * k, 3.8 * k)])


def ic_settings(c, k):
  for y in (6.0, 12.0, 18.0):
    c.fill(polyline([(3.2 * k, y * k), (20.8 * k, y * k)], 1.9 * k))
  c.fill([circle_poly(14.6 * k, 6 * k, 2.5 * k)])
  c.fill([circle_poly(8.4 * k, 12 * k, 2.5 * k)])
  c.fill([circle_poly(14.6 * k, 18 * k, 2.5 * k)])


def ic_profile(c, k):
  c.fill([circle_poly(12 * k, 12 * k, 9.6 * k)])
  c.erase([circle_poly(12 * k, 12 * k, 7.8 * k)])
  c.fill([circle_poly(12 * k, 9.6 * k, 2.6 * k)])
  c.fill([rrect_poly(7.6 * k, 14.6 * k, 8.8 * k, 5.4 * k, 2.7 * k)])


def ic_camera(c, k):
  c.fill([rrect_poly(2 * k, 6 * k, 20 * k, 13.5 * k, 3 * k)])
  c.fill([rrect_poly(8.4 * k, 3.2 * k, 7.2 * k, 3.6 * k, 1.4 * k)])
  c.erase([circle_poly(12 * k, 12.8 * k, 3.7 * k)])
  c.fill([circle_poly(12 * k, 12.8 * k, 3.7 * k)])
  c.erase([circle_poly(12 * k, 12.8 * k, 2.4 * k)])


def ic_attach(c, k):
  # paperclip: big hook + inner hook, both open at the top right
  c.fill(polyline(arc_pts(12.2 * k, 13.4 * k, 5.0 * k, 200, 40), 2.1 * k))
  c.fill(polyline([(16.4 * k, 12.0 * k), (16.4 * k, 8.0 * k)] + arc_pts(13.6 * k, 8.0 * k, 2.8 * k, 0, -180)
                   + [(10.8 * k, 13.6 * k), (10.8 * k, 16.4 * k)], 2.1 * k))


def ic_send(c, k):
  c.fill([[(2.5 * k, 20.5 * k), (22 * k, 12 * k), (2.5 * k, 3.5 * k), (2.5 * k, 9.9 * k),
           (13.4 * k, 12 * k), (2.5 * k, 14.1 * k)]])


def ic_back(c, k):
  c.fill(polyline([(15 * k, 4.6 * k), (7.6 * k, 12 * k), (15 * k, 19.4 * k)], 2.4 * k))


def ic_chevron_right(c, k):
  c.fill(polyline([(9.5 * k, 5 * k), (16.5 * k, 12 * k), (9.5 * k, 19 * k)], 2.2 * k))


def ic_checks(c, k):
  c.fill(polyline([(2.5 * k, 12.5 * k), (6.5 * k, 16.5 * k), (15 * k, 7 * k)], 2.2 * k))
  c.fill(polyline([(9.5 * k, 15 * k), (11.5 * k, 17 * k), (21.5 * k, 6.5 * k)], 2.2 * k))


def ic_pin(c, k):
  c.fill([circle_poly(12 * k, 9 * k, 5 * k)])
  c.fill([[(7.8 * k, 12 * k), (16.2 * k, 12 * k), (12 * k, 20.5 * k)]])


# --- settings menu glyphs (drawn white, placed on coloured rounded squares)
def g_account(c, k):
  c.fill([circle_poly(12 * k, 8.4 * k, 3.6 * k)])
  c.fill([rrect_poly(5.2 * k, 13.6 * k, 13.6 * k, 8.4 * k, 4.2 * k)])


def g_chats(c, k):
  c.fill([rrect_poly(3 * k, 4 * k, 18 * k, 13 * k, 3.6 * k)])
  c.fill([[(7.6 * k, 14 * k), (7.6 * k, 20 * k), (13 * k, 16 * k)]])


def g_privacy(c, k):
  c.fill([circle_poly(8.6 * k, 8 * k, 3.8 * k)])
  c.erase([circle_poly(8.6 * k, 8 * k, 1.9 * k)])
  c.fill(polyline([(8.6 * k, 11.2 * k), (8.6 * k, 19.4 * k)], 2.4 * k))
  c.fill(polyline([(11.6 * k, 14 * k), (17.4 * k, 14 * k)], 2.2 * k))
  c.fill(polyline([(11.6 * k, 17.6 * k), (15.6 * k, 17.6 * k)], 2.2 * k))


def g_bell(c, k):
  c.fill([[(6 * k, 16.5 * k), (6.6 * k, 15 * k), (6.6 * k, 10 * k), (12 * k, 4.4 * k), (17.4 * k, 10 * k),
           (17.4 * k, 15 * k), (18 * k, 16.5 * k)]])
  c.fill([rrect_poly(4.4 * k, 16 * k, 15.2 * k, 2.8 * k, 1.4 * k)])
  c.fill([circle_poly(12 * k, 20 * k, 2.0 * k)])


def g_data(c, k):
  c.fill([circle_poly(12 * k, 12 * k, 8.4 * k)])
  c.erase([[(12 * k, 12 * k), (12 * k, 3.6 * k), (20.4 * k, 12 * k)]])
  c.fill([[(12 * k, 12.6 * k), (12 * k, 3.6 * k), (20.4 * k, 12.6 * k)]])


def g_folder(c, k):
  c.fill([rrect_poly(3 * k, 6.4 * k, 18 * k, 12.6 * k, 2.6 * k)])
  c.fill([rrect_poly(3 * k, 3.6 * k, 8 * k, 5 * k, 2 * k)])


def g_devices(c, k):
  c.fill([rrect_poly(2.6 * k, 4 * k, 18.8 * k, 12.4 * k, 2.4 * k)])
  c.erase([rrect_poly(4.6 * k, 6 * k, 14.8 * k, 8.4 * k, 1.2 * k)])
  c.fill([rrect_poly(9 * k, 17 * k, 6 * k, 2.6 * k, 1.3 * k)])
  c.fill([rrect_poly(6 * k, 19 * k, 12 * k, 2.4 * k, 1.2 * k)])


def g_battery(c, k):
  c.fill([rrect_poly(2.6 * k, 6.4 * k, 16.4 * k, 11.2 * k, 3 * k)])
  c.erase([rrect_poly(4.8 * k, 8.6 * k, 12 * k, 6.8 * k, 1.6 * k)])
  c.fill([rrect_poly(20 * k, 10.4 * k, 2.2 * k, 3.2 * k, 1 * k)])


def g_edit(c, k):
  c.fill([[(4 * k, 16.4 * k), (5.6 * k, 20 * k), (9.2 * k, 18.4 * k), (20 * k, 7.6 * k), (16.4 * k, 4 * k)]])


def g_gear(c, k):
  c.fill([circle_poly(12 * k, 12 * k, 8.2 * k)])
  c.erase([circle_poly(12 * k, 12 * k, 3.2 * k)])
  for i in range(8):
    a = math.pi * i / 4
    c.fill([circle_poly(12 * k + 7.4 * k * math.cos(a), 12 * k + 7.4 * k * math.sin(a), 2.2 * k)])


def g_photo(c, k):
  c.fill([rrect_poly(3 * k, 6.6 * k, 15 * k, 12 * k, 2.8 * k)])
  c.fill([rrect_poly(8.4 * k, 4 * k, 6 * k, 3.2 * k, 1.4 * k)])
  c.erase([circle_poly(10.5 * k, 12.6 * k, 3.2 * k)])
  c.fill(polyline([(19.4 * k, 6 * k), (19.4 * k, 12 * k)], 2.2 * k))
  c.fill(polyline([(16.4 * k, 9 * k), (22.4 * k, 9 * k)], 2.2 * k))


def g_qr(c, k):
  for (x, y) in ((3.4, 3.4), (14.2, 3.4), (3.4, 14.2)):
    c.fill([rrect_poly(x * k, y * k, 6.6 * k, 6.6 * k, 1.6 * k)])
    c.erase([rrect_poly((x + 2) * k, (y + 2) * k, 2.6 * k, 2.6 * k, 0.6 * k)])
  for (x, y, s) in ((13.6, 13.6, 2.6), (17.8, 13.6, 2.6), (13.6, 17.8, 2.6), (17.8, 17.8, 2.6)):
    c.fill([rrect_poly(x * k, y * k, s * k, s * k, 0.7 * k)])


def g_online(c, k):
  c.fill([circle_poly(12 * k, 12 * k, 6.2 * k)])
  c.erase([circle_poly(12 * k, 12 * k, 4.4 * k)])
  c.fill([circle_poly(12 * k, 12 * k, 2.4 * k)])


ICONS = {
  'ic_search': ic_search,
  'ic_more': ic_more,
  'ic_add': ic_add,
  'ic_chats': ic_chats,
  'ic_contacts': ic_contacts,
  'ic_settings': ic_settings,
  'ic_profile': ic_profile,
  'ic_camera': ic_camera,
  'ic_attach': ic_attach,
  'ic_send': ic_send,
  'ic_back': ic_back,
  'ic_chevron_right': ic_chevron_right,
  'ic_checks': ic_checks,
  'ic_pin': ic_pin,
  'ic_g_account': g_account,
  'ic_g_chats': g_chats,
  'ic_g_privacy': g_privacy,
  'ic_g_bell': g_bell,
  'ic_g_data': g_data,
  'ic_g_folder': g_folder,
  'ic_g_devices': g_devices,
  'ic_g_battery': g_battery,
  'ic_g_edit': g_edit,
  'ic_g_gear': g_gear,
  'ic_g_photo': g_photo,
  'ic_g_qr': g_qr,
  'ic_g_online': g_online,
}


def main():
  for bucket, size in BUCKETS:
    out = os.path.join(RES, 'drawable-' + bucket)
    os.makedirs(out, exist_ok=True)
    k = size / 24.0
    for name, fn in ICONS.items():
      c = Canvas(size)
      fn(c, k)
      write_png(os.path.join(out, name + '.png'), c.png(), size)
    print('generated', bucket, size, 'px', len(ICONS), 'icons')


if __name__ == '__main__':
  main()
