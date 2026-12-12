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

# Test-only files generated on the ephemeral CI emulator. No external audio.
import math, wave
from array import array
def prepare_tracks():
    for tempo, title in [(120,'Sea Glass'), (125,'Night Ride')]:
        rate=22050
        seconds=72
        source=Path(str(tempo)+'.wav')
        mp3=source.with_suffix('.mp3')
        sound=array('h')
        for i in range(rate*seconds):
            t=i/rate
            beat=t*tempo/60
            p=beat % 1 *60/tempo
            amp=11500 if 32<t<55 else 2100
            sig=(0.58 if int(beat)%4 else 1.0) * math.sin(2*math.pi*96*p)* math.exp(-22*p)+0.07*math.sin(2*math.pi*t*330)
            sound.append(int(amp*sig))
        with wave.open(str(source),'wb') as f:
            f.setparams((1,2,rate,len(sound),'NONE',''))
            f.writeframes(sound.tobytes())
        subprocess.check_call(['lame','--quiet','--tt',title,'--ta','Test Artist','-b','80',str(source),str(mp3)])
        path='/sdcard/Music/'+mp3.name
        adb('push',str(mp3),path)
        adb('shell','am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file://'+path)

def test_personal():
    adb('shell','am','force-stop',package)
    prepare_tracks()
    time.sleep(2)
    print(adb('shell','content','query','--uri','content://media/external/audio/media','--projection','_id:title:is_music:duration').decode())
    adb('shell','am','start','-W','-n',package+'/com.example.MainActivity')
    time.sleep(5)
    tap('Auto DJ')
    time.sleep(1)
    tap('Start mix')
    time.sleep(7)
    capture('personal')
    titles=['Sea Glass','Night Ride']
    def playing():
        root=ui()
        return next(n.get('text') for n in root.iter('node') if n.get('text') in titles)
    first=playing()
    tap('Mix in the next track')
    time.sleep(5)
    capture('personal-next')
    assert first != playing()
    tap('Stop mix')
    print('Two different local MP3s played, personal library prioritized',flush=True)


adb('shell','wm','size','720x1560')
adb('shell','wm','density','300')
adb('install','-g','Vinora-DJ-debug.apk')
adb('install','-g','app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk')
tests=adb('shell', 'am', 'instrument', '-w', '-e', 'class','com.example.audio.dj.AutoDjPlaybackTest', package+'.test/androidx.test.runner.AndroidJUnitRunner')
print(tests.decode(),flush=True)
(output/'device-tests.txt').write_bytes(tests)
adb('shell','am','start','-W','-n',package+'/com.example.MainActivity')
try:
    time.sleep(16)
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
    test_personal()
    assert b'OK (1 test)' in tests
finally:
    capture('last')
    (output/'logcat.txt').write_bytes(adb('logcat','-d'))
