#!/usr/bin/env python3
"""Telefer Vulkan shaders.

The Android toolchain here has no GLSL compiler, so the two shaders the native
(C) auth screen needs are assembled straight into SPIR-V words and written to
app/jni/telefer_shaders.h.

  * vertex   — passes the full-screen triangle through
  * fragment — draws the rounded button mask and the expanding white ripple
               wave (the same "pulse" Java views get, but computed on the GPU)

Run:  python3 tools/gen-vulkan-shaders.py
"""
import os
import struct

MAGIC = 0x07230203
VERSION = 0x00010000

OP = dict(
  Capability=17, MemoryModel=14, EntryPoint=15, ExecutionMode=16, ExtInstImport=11,
  ExtInst=12, TypeVoid=19, TypeBool=20, TypeInt=21, TypeFloat=22, TypeVector=23,
  TypeStruct=30, TypePointer=32, TypeFunction=33, Constant=43, ConstantComposite=44,
  Function=54, FunctionEnd=56, Variable=59, Load=61, Store=62, AccessChain=65,
  Decorate=71, VectorShuffle=79, CompositeConstruct=80, CompositeExtract=81, Label=248, Return=253,
  FAdd=129, FSub=132, FMul=133,
)

DECOR = dict(Block=2, BuiltIn=11, Location=30, Offset=35)
STORAGE = dict(Input=1, Output=3, PushConstant=9)
EXEC = dict(Vertex=0, Fragment=4)
MODE = dict(OriginUpperLeft=7)
GLSL = dict(FAbs=4, FMax=40, FClamp=43, FMix=46, Length=66)

# layout of the push constant block (must match telefer_vulkan.c)
PUSH = dict(center=0, half=8, rippleCenter=16, radius=24, rippleRadius=28,
            rippleAlpha=32, pad=36, bg=48, button=64, size=80)


def pack_float(value):
  return struct.unpack('<I', struct.pack('<f', value))[0]


class Shader:
  def __init__(self):
    self.capabilities = []
    self.ext_imports = []
    self.memory_model = []
    self.entry_points = []
    self.exec_modes = []
    self.annotations = []
    self.types = []
    self.globals = []
    self.functions = []
    self.next_id = 1
    self.cache = {}

  # ---------------------------------------------------------------- helpers
  def new_id(self):
    i = self.next_id
    self.next_id += 1
    return i

  @staticmethod
  def words(opcode, args):
    return [((len(args) + 1) << 16) | opcode] + list(args)

  def s(self, text):
    data = text.encode('utf-8') + b'\0'
    while len(data) % 4:
      data += b'\0'
    return [int.from_bytes(data[i:i + 4], 'little') for i in range(0, len(data), 4)]

  def t_void(self):
    if 'void' not in self.cache:
      i = self.new_id()
      self.types += self.words(OP['TypeVoid'], [i])
      self.cache['void'] = i
    return self.cache['void']

  def t_int(self):
    if 'int' not in self.cache:
      i = self.new_id()
      self.types += self.words(OP['TypeInt'], [i, 32, 1])
      self.cache['int'] = i
    return self.cache['int']

  def t_float(self):
    if 'f32' not in self.cache:
      i = self.new_id()
      self.types += self.words(OP['TypeFloat'], [i, 32])
      self.cache['f32'] = i
    return self.cache['f32']

  def t_vec(self, n):
    key = 'v%d' % n
    if key not in self.cache:
      i = self.new_id()
      self.types += self.words(OP['TypeVector'], [i, self.t_float(), n])
      self.cache[key] = i
    return self.cache[key]

  def t_ptr(self, storage, target):
    key = 'p%s_%s' % (storage, target)
    if key not in self.cache:
      i = self.new_id()
      self.types += self.words(OP['TypePointer'], [i, STORAGE[storage], target])
      self.cache[key] = i
    return self.cache[key]

  def c_int(self, value):
    key = 'ci%d' % value
    if key not in self.cache:
      i = self.new_id()
      self.types += self.words(OP['Constant'], [self.t_int(), i, value & 0xFFFFFFFF])
      self.cache[key] = i
    return self.cache[key]

  def c_float(self, value):
    key = 'cf%r' % value
    if key not in self.cache:
      i = self.new_id()
      self.types += self.words(OP['Constant'], [self.t_float(), i, pack_float(value)])
      self.cache[key] = i
    return self.cache[key]

  def c_vec(self, values):
    key = 'cv%r' % (values,)
    if key not in self.cache:
      i = self.new_id()
      self.types += self.words(OP['ConstantComposite'],
                               [self.t_vec(len(values)), i] + [self.c_float(v) for v in values])
      self.cache[key] = i
    return self.cache[key]

  def entry_point(self, model, entry_id, name, interfaces):
    self.entry_points += self.words(OP['EntryPoint'], [EXEC[model], entry_id] + self.s(name) + list(interfaces))

  def serialize(self):
    words = [MAGIC, VERSION, 0, self.next_id, 0]
    for bucket in (self.capabilities, self.ext_imports, self.memory_model, self.entry_points,
                   self.exec_modes, self.annotations, self.types, self.globals, self.functions):
      words += bucket
    return words


def vertex_shader():
  sh = Shader()
  sh.capabilities += sh.words(OP['Capability'], [1])  # Shader
  sh.memory_model += sh.words(OP['MemoryModel'], [0, 1])  # Logical, GLSL 450

  v2, v4 = sh.t_vec(2), sh.t_vec(4)
  pin, pout = sh.t_ptr('Input', v2), sh.t_ptr('Output', v4)
  fn_type = sh.new_id()
  sh.types += sh.words(OP['TypeFunction'], [fn_type, sh.t_void()])

  in_pos, out_pos, entry, label = sh.new_id(), sh.new_id(), sh.new_id(), sh.new_id()
  sh.entry_point('Vertex', entry, 'main', [in_pos, out_pos])
  sh.annotations += sh.words(OP['Decorate'], [in_pos, DECOR['Location'], 0])
  sh.annotations += sh.words(OP['Decorate'], [out_pos, DECOR['BuiltIn'], 0])  # Position
  sh.globals += sh.words(OP['Variable'], [pin, in_pos, STORAGE['Input']])
  sh.globals += sh.words(OP['Variable'], [pout, out_pos, STORAGE['Output']])

  sh.functions += sh.words(OP['Function'], [sh.t_void(), entry, 0, fn_type])
  sh.functions += sh.words(OP['Label'], [label])
  pos = sh.new_id()
  x, y, out_vec = sh.new_id(), sh.new_id(), sh.new_id()
  sh.functions += sh.words(OP['Load'], [v2, pos, in_pos])
  sh.functions += sh.words(OP['CompositeExtract'], [sh.t_float(), x, pos, 0])
  sh.functions += sh.words(OP['CompositeExtract'], [sh.t_float(), y, pos, 1])
  sh.functions += sh.words(OP['CompositeConstruct'], [v4, out_vec, x, y, sh.c_float(0.0), sh.c_float(1.0)])
  sh.functions += sh.words(OP['Store'], [out_pos, out_vec])
  sh.functions += sh.words(OP['Return'], [])
  sh.functions += sh.words(OP['FunctionEnd'], [])
  return sh.serialize()


def fragment_shader():
  sh = Shader()
  sh.capabilities += sh.words(OP['Capability'], [1])
  sh.memory_model += sh.words(OP['MemoryModel'], [0, 1])
  glsl = sh.new_id()
  sh.ext_imports += sh.words(OP['ExtInstImport'], [glsl] + sh.s('GLSL.std.450'))

  f32, v2, v4 = sh.t_float(), sh.t_vec(2), sh.t_vec(4)

  # push constant block
  struct_id = sh.new_id()
  members = [v2, v2, v2, f32, f32, f32, f32, v4, v4]
  sh.types += sh.words(OP['TypeStruct'], [struct_id] + members)
  sh.annotations += sh.words(OP['Decorate'], [struct_id, DECOR['Block']])
  for index, key in enumerate(['center', 'half', 'rippleCenter', 'radius', 'rippleRadius',
                               'rippleAlpha', 'pad', 'bg', 'button']):
    sh.annotations += sh.words(OP['Decorate'], [struct_id, DECOR['Offset'], index, PUSH[key]])
  pc_ptr = sh.t_ptr('PushConstant', struct_id)
  pc_v2 = sh.t_ptr('PushConstant', v2)
  pc_f32 = sh.t_ptr('PushConstant', f32)
  pc_v4 = sh.t_ptr('PushConstant', v4)

  out_ptr = sh.t_ptr('Output', v4)
  fn_type = sh.new_id()
  sh.types += sh.words(OP['TypeFunction'], [fn_type, sh.t_void()])

  out_color, frag_coord, pc, entry, label = sh.new_id(), sh.new_id(), sh.new_id(), sh.new_id(), sh.new_id()
  sh.entry_point('Fragment', entry, 'main', [out_color, frag_coord])
  sh.exec_modes += sh.words(OP['ExecutionMode'], [entry, MODE['OriginUpperLeft']])
  sh.annotations += sh.words(OP['Decorate'], [out_color, DECOR['Location'], 0])
  sh.annotations += sh.words(OP['Decorate'], [frag_coord, DECOR['BuiltIn'], 15])  # FragCoord
  sh.globals += sh.words(OP['Variable'], [out_ptr, out_color, STORAGE['Output']])
  sh.globals += sh.words(OP['Variable'], [sh.t_ptr('Input', v4), frag_coord, STORAGE['Input']])
  sh.globals += sh.words(OP['Variable'], [pc_ptr, pc, STORAGE['PushConstant']])

  def member(index, ptr_type, value_type):
    chain = sh.new_id()
    sh.functions.extend(sh.words(OP['AccessChain'], [ptr_type, chain, pc, sh.c_int(index)]))
    load = sh.new_id()
    sh.functions.extend(sh.words(OP['Load'], [value_type, load, chain]))
    return load

  def ext(instruction, result_type, *args):
    result = sh.new_id()
    sh.functions.extend(sh.words(OP['ExtInst'], [result_type, result, glsl, GLSL[instruction]] + list(args)))
    return result

  def op(opcode, result_type, *args):
    result = sh.new_id()
    sh.functions.extend(sh.words(OP[opcode], [result_type, result] + list(args)))
    return result

  sh.functions += sh.words(OP['Function'], [sh.t_void(), entry, 0, fn_type])
  sh.functions += sh.words(OP['Label'], [label])

  zero, one, half_c = sh.c_float(0.0), sh.c_float(1.0), sh.c_float(0.5)
  zero2, white = sh.c_vec((0.0, 0.0)), sh.c_vec((1.0, 1.0, 1.0, 1.0))

  center = member(0, pc_v2, v2)
  half = member(1, pc_v2, v2)
  ripple_center = member(2, pc_v2, v2)
  radius = member(3, pc_f32, f32)
  ripple_radius = member(4, pc_f32, f32)
  ripple_alpha = member(5, pc_f32, f32)
  background = member(7, pc_v4, v4)
  button = member(8, pc_v4, v4)

  frag4 = op('Load', v4, frag_coord)
  p = op('VectorShuffle', v2, frag4, frag4, 0, 1)

  # rounded-rect coverage
  d1 = op('FSub', v2, p, center)
  d2 = ext('FAbs', v2, d1)
  d3 = op('FSub', v2, d2, half)
  radius2 = op('CompositeConstruct', v2, radius, radius)
  d4 = op('FAdd', v2, d3, radius2)
  d5 = ext('FMax', v2, d4, zero2)
  length1 = ext('Length', f32, d5)
  dist = op('FSub', f32, length1, radius)
  edge = op('FSub', f32, half_c, dist)
  coverage = ext('FClamp', f32, edge, zero, one)

  # expanding ripple wave
  r1 = op('FSub', v2, p, ripple_center)
  r2 = ext('Length', f32, r1)
  r3 = op('FSub', f32, ripple_radius, r2)
  wave = ext('FClamp', f32, r3, zero, one)
  ripple = op('FMul', f32, wave, ripple_alpha)

  filled = ext('FMix', v4, background, button, coverage)
  lit = ext('FMix', v4, filled, white, ripple)
  sh.functions += sh.words(OP['Store'], [out_color, lit])
  sh.functions += sh.words(OP['Return'], [])
  sh.functions += sh.words(OP['FunctionEnd'], [])
  return sh.serialize()


def validate(words, label):
  assert words[0] == MAGIC, 'bad magic'
  bound = words[3]
  i = 5
  defined = set()
  while i < len(words):
    word = words[i]
    count, opcode = word >> 16, word & 0xFFFF
    assert count > 0, '%s: zero word count at %d' % (label, i)
    assert i + count <= len(words), '%s: truncated instruction at %d' % (label, i)
    if opcode != OP['EntryPoint']:
      for k in range(1, count):
        value = words[i + k]
        # ids of results follow the opcode word; only check the obvious ones
        if opcode in (OP['Load'], OP['Store'], OP['FSub'], OP['FAdd'], OP['FMul'],
                      OP['ExtInst'], OP['TypeVector'], OP['TypePointer'], OP['Variable'],
                      OP['Decorate'], OP['Constant'], OP['ConstantComposite']):
          if k == 1 or (opcode in (OP['Load'], OP['Store'], OP['FSub'], OP['FAdd'], OP['FMul'])
                        and k <= 3):
            assert value == 0 or value < bound, '%s: id %d out of bound %d' % (label, value, bound)
    i += count
  assert i == len(words), '%s: trailing bytes' % label
  print('%s: %d words, %d ids, ok' % (label, len(words), bound))


def emit_c_array(name, words):
  lines = ['static const uint32_t %s[] = {' % name]
  for i in range(0, len(words), 6):
    chunk = ', '.join('0x%08xu' % w for w in words[i:i + 6])
    lines.append('  %s,' % chunk)
  lines.append('};')
  return '\n'.join(lines)


def main():
  here = os.path.dirname(os.path.abspath(__file__))
  out_path = os.path.join(here, '..', 'app', 'jni', 'telefer_shaders.h')
  vertex = vertex_shader()
  fragment = fragment_shader()
  validate(vertex, 'vertex')
  validate(fragment, 'fragment')
  header = ['/* Generated by tools/gen-vulkan-shaders.py — do not edit. */',
            '#pragma once',
            '#include <stdint.h>',
            '',
            emit_c_array('telefer_vertex_spirv', vertex),
            '',
            emit_c_array('telefer_fragment_spirv', fragment),
            '',
            'static const uint32_t telefer_push_constant_size = %du;' % PUSH['size'],
            '']
  with open(out_path, 'w') as f:
    f.write('\n'.join(header))
  print('vertex   words:', len(vertex))
  print('fragment words:', len(fragment))
  print('written:', os.path.relpath(out_path))


if __name__ == '__main__':
  main()
