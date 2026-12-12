import re
import subprocess
import time
from pathlib import Path
import xml.etree.ElementTree as ET

output = Path('capture')
output.mkdir(exist_ok=True)
package = 'com.aistudio.plinthaudio.vxqrkm'
def adb(*args):
    return subprocess.check_output(['adb', *args])

def capture(name):
    (output/(name+'.png')).write_bytes(adb('exec-out','screencap','-p'))
    (output/(name+'.txt')).write_bytes(adb('shell','dumpsys','media_session'))

def ui():
    adb('shell','uiautomator','dump','/sdcard/window.xml')
    xml=adb('exec-out','cat','/sdcard/window.xml')
    (output/'window.xml').write_bytes(xml)
    root=ET.fromstring(xml)
    print([n.get('text') or n.get('content-desc') for n in root.iter('node') if n.get('text') or n.get('content-desc')],flush=True)
    return root

def tap(label):
    for _ in range(4):
        for node in ui().iter('node'):
            if node.get('content-desc') == label:
                x,y,X,Y=map(int,re.findall(r'\d+',node.get('bounds')))
                adb('shell','input','tap',str((x+X)//2),str((y+Y)//2))
                return
        time.sleep(1)
    raise RuntimeError('Missing control '+label)

adb('install','-g','Vinora-DJ-debug.apk')
adb('install','-g','app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')
tests=adb('shell', 'am', 'instrument', '-w', '-e', 'class','com.example.audio.dj.AutoDjPlaybackTest', package+'.test/androidx.test.runner.AndroidJUnitRunner')
print(tests.decode(),flush=True)
(output/'device-tests.txt').write_bytes(tests)
adb('shell','am','start','-W','-n',package+'/com.example.MainActivity')
try:
    time.sleep(12)
    tap('Auto DJ')
    time.sleep(2)
    capture('idle')
    tap('Start mix')
    time.sleep(6)
    capture('playing')
    tap('Pause')
    time.sleep(1)
    capture('paused')
    tap('Play')
    time.sleep(1)
    tap('Mix in the next track')
    time.sleep(1.2)
    capture('mix')
    time.sleep(4)
    capture('second')
    tap('Stop mix')
    time.sleep(1)
    capture('stopped')
    assert any(n.get('content-desc') == 'Start mix' for n in ui().iter('node'))
    assert b'OK (1 test)' in tests
finally:
    capture('last')
    (output/'logcat.txt').write_bytes(adb('logcat','-d'))
