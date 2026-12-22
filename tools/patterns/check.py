#!/usr/bin/env python3
"""
Checks the app's text patterns with ICU, the engine behind java.util.regex on Android. The unit tests run
on the engine of the JDK: a pattern that only the JDK understands passes there and closes the app on a
phone, as soon as the class that holds it is first used.

    MERKS_PATTERNS=/tmp/patterns.jsonl ./gradlew testGithubDebugUnitTest --tests '*PatternDump'
    python3 tools/patterns/check.py /tmp/patterns.jsonl

Fails when a pattern does not compile, and says where ICU finds something else in the sample texts than the JDK.
"""
import ctypes
import glob
import json
import re
import sys

UREGEX = {2: 2, 4: 4, 8: 8, 32: 32}  # case, comments, multiline, dotall: the same numbers in both

# Known and welcome: to ICU a no-break space is a space ("\\s"), to the JDK not. And emoji are two units, between which the JDK looks too.
KNOWN = re.compile('[\u00a0\u2000-\u200b\u202f\u3000\U00010000-\U0010ffff]')


def load():
    """The ICU library of this computer, and the ending its functions carry ("_74")."""
    for path in sorted(glob.glob('/usr/lib/*/libicui18n.so.*') + glob.glob('/usr/lib/libicui18n.so.*')):
        version = re.search(r'\.so\.(\d+)$', path)
        if version:
            return ctypes.CDLL(path), '_' + version.group(1)
    return None, None


class Icu:
    def __init__(self, lib, ending):
        p, i, e = ctypes.c_void_p, ctypes.c_int32, ctypes.POINTER(ctypes.c_int)

        def function(name, args, result=None):
            f = getattr(lib, name + ending)
            f.argtypes, f.restype = args, result
            return f

        self.open = function('uregex_open', [p, i, ctypes.c_uint32, p, e], p)
        self.close = function('uregex_close', [p])
        self.text = function('uregex_setText', [p, p, i, e])
        self.next = function('uregex_findNext', [p, e], ctypes.c_int8)
        self.groups = function('uregex_groupCount', [p, e], i)
        self.start = function('uregex_start', [p, i, e], i)
        self.end = function('uregex_end', [p, i, e], i)

    @staticmethod
    def units(s):
        data = s.encode('utf-16-le', 'surrogatepass')
        return ctypes.create_string_buffer(data + b'\0\0'), len(data) // 2

    def compile(self, pattern, flags):
        error = ctypes.c_int(0)
        text, length = self.units(pattern)
        handle = self.open(text, length, sum(v for k, v in UREGEX.items() if flags & k), None, ctypes.byref(error))
        return handle if handle and error.value <= 0 else None

    def find(self, handle, sample):
        """Every match with its groups, written as PatternDump does."""
        error = ctypes.c_int(0)
        self.text(handle, sample[0], sample[1], ctypes.byref(error))
        found = []
        while len(found) < 20 and self.next(handle, ctypes.byref(error)):
            groups = range(self.groups(handle, ctypes.byref(error)) + 1)
            found.append(','.join('%d,%d' % (self.start(handle, g, ctypes.byref(error)), self.end(handle, g, ctypes.byref(error))) for g in groups))
        return ';'.join(found) if error.value <= 0 else 'error %d' % error.value


def main(path):
    lib, ending = load()
    if lib is None:
        print('No ICU library here: nothing checked.')
        return 0
    icu = Icu(lib, ending)
    lines = [json.loads(line) for line in open(path, encoding='utf-8')]
    samples = lines[0]['samples']
    ready = [(str(i), icu.units(s)) for i, s in enumerate(samples) if not KNOWN.search(s)]
    broken = other = 0
    for p in lines[1:]:
        handle = icu.compile(p['pattern'], p['flags'])
        if handle is None:
            broken += 1
            print('DOES NOT COMPILE ON ANDROID: %s\n    %s' % (p['where'], p['pattern']))
            continue
        differs = [i for i, s in ready if icu.find(handle, s) != p['found'].get(i, '')]
        if differs:
            other += 1
            print('finds something else: %s, e.g. in "%s"\n    %s' % (p['where'], samples[int(differs[0])][:80], p['pattern'][:200]))
        icu.close(handle)
    print('%d patterns on %d texts with ICU %s: %d do not compile, %d find something else.' % (len(lines) - 1, len(samples), ending[1:], broken, other))
    return 1 if broken else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1]))
