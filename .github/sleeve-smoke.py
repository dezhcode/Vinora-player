import re
import subprocess
import time
from pathlib import Path
import xml.etree.ElementTree as ET

output = Path('capture')
output.mkdir(exist_ok=True)
package = 'com.aistudio.plinthaudio.vxqrkm.sleeve'
def adb(*args):
    return subprocess.check_output(['adb', *args])

def capture(name):
    (output/(name+'.png')).write_bytes(adb('exec-out','screencap','-p'))
    (output/(name+'.txt')).write_bytes(adb('shell','dumpsys','media_session'))

def ui():
    for retry in range(5):
        result=adb('shell','uiautomator','dump','/sdcard/window.xml')
        if b'dumped to' in result: break
        time.sleep(1)
    else: raise RuntimeError('No foreground Android accessibility window')
    xml=adb('exec-out','cat','/sdcard/window.xml')
    (output/'window.xml').write_bytes(xml)
    root=ET.fromstring(xml)
    print([n.get('text') or n.get('content-desc') for n in root.iter('node') if n.get('text') or n.get('content-desc')],flush=True)
    return root

def tap(label):
    for _ in range(4):
        for node in ui().iter('node'):
            if label in [node.get('content-desc'), node.get('text')]:
                x,y,X,Y=map(int,re.findall(r'\d+',node.get('bounds')))
                adb('shell','input','tap',str((x+X)//2),str((y+Y)//2))
                return
        time.sleep(1)
    raise RuntimeError('Missing control '+label)

# Test-only files generated on the ephemeral CI emulator. No external audio.
import math, wave
from array import array
def prepare_tracks():
    for tempo, title in [(120,'Sea Glass'), (125,'Night Ride'), (98,'Unprinted')]:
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
        subprocess.check_call(['lame','--quiet','--tt',title,'--ta','Plinth Sessions','--tl', title,*sleeve(tempo),'-b','80',str(source),str(mp3)])
        path='/sdcard/Music/'+mp3.name
        adb('push',str(mp3),path)
        adb('shell','am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file://'+path)

# Deterministic, high-saturation embedded MP3 test patterns with a range of luminances.
import struct, zlib
def sleeve(tempo):
    if tempo == 98:
        return []
    warm = tempo == 125
    colors = ['602156','e73b42','ffad56','ffec9c','dc4d34','a12346','621c48','271831'] if warm else ['00102e','075885','26bbbf','e6ffe0','0e7f8e','07566a','082f51','05172e']
    colors = [list(bytes.fromhex(c)) for c in colors]
    def blend(i,j,f):
        return bytes(int(a+(b-a)*min(1,max(f,0))) for a,b in zip(colors[i],colors[j]))
    def chunk(name,data):
        return struct.pack('>I',len(data))+name+data+struct.pack('>I',zlib.crc32(name+data))
    w=640
    rows=bytearray()
    for y in range(w):
        rows.append(0)
        back=blend(0,1,y/170) if y<170 else blend(1,2,(y-170)/200)
        sun=blend(3,2,(y-251)/160)
        for x in range(w):
            pixel=sun if (x-368)**2+(y-238)**2<132**2 else back
            for i in range(4):
                a=x/81+1.66*i
                ridge=320+i*67+42*math.sin(a)+9*math.cos(a*3.2)+3*math.sin(9*a)+2*math.sin(17*a)
                if y>ridge:
                    pixel=blend(4+i,min(7,5+i),(y-ridge)/145)
            rows.extend(pixel)
    path=Path(str(tempo)+'.png')
    path.write_bytes(b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',w,w,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(bytes(rows)))+chunk(b'IEND',b''))
    return ['--ti',str(path)]

def open_record():
    adb('shell','am','start','-W','-n',package+'/com.example.MainActivity')
    time.sleep(14)
    capture('library')
    tap('Library')
    time.sleep(1)
    tap(next(n.get('text') for n in ui().iter('node') if n.get('text') in ['Unprinted','Sea Glass','Night Ride']))
    time.sleep(3)

def await_audio(playing=True, previous=None, title=None):
    target = b'PLAYING(3)' if playing else b'PAUSED(2)'
    for _ in range(45):
        state = adb('shell', 'dumpsys', 'media_session')
        desc = re.search(rb'description=(Unprinted|Sea Glass|Night Ride),', state)
        if desc and target in state:
            name = desc.group(1).decode()
            if name != previous and (not title or title == name):
                print('Now playing', name, target, flush=True)
                time.sleep(2)
                return name
        time.sleep(.4)
    raise RuntimeError('MediaSession mismatch '+str((playing,previous,title)))

def touch(x,y):
    adb('shell','input','tap',str(x),str(y))

adb('shell','wm','size','720x1600')
adb('shell','wm','density','300')
adb('install','-g','Vinora-Player-debug.apk')
adb('install','-g','Vinora-Preview.apk')
try:
    prepare_tracks()
    time.sleep(3)
    print(adb('shell','content','query','--uri','content://media/external/audio/media','--projection','_id:title:is_music:duration').decode())
    open_record()
    seen=set()
    last=None
    for i in range(3):
        name=await_audio(previous=last)
        seen.add(name)
        capture(name.replace(' ',''))
        last=name
        if i<2: touch(550,1319)
    assert len(seen)==3
    touch(360,1319)
    await_audio(playing=False)
    capture('paused')
    touch(360,1319)
    await_audio()
    touch(170,1319)
    time.sleep(1)
    capture('previous')
    # Return to the library, start a particular cover and pause the clock for accessibility snapshots.
    touch(78,100)
    time.sleep(3)
    tap('Sea Glass')
    await_audio(title='Sea Glass')
    touch(360,1319)
    await_audio(playing=False,title='Sea Glass')
    touch(642,100)
    time.sleep(1)
    tap('Settings')
    tap('Titanium Dark')
    time.sleep(1)
    adb('shell','input','keyevent','4')
    time.sleep(2)
    capture('dark')
    touch(642,100)
    time.sleep(1)
    tap('Settings')
    tap('فارسی (RTL)')
    time.sleep(1)
    adb('shell','input','keyevent','4')
    time.sleep(2)
    touch(360,1319)
    await_audio(title='Sea Glass')
    capture('persian')
    print('Now Playing tested with three local MP3s',flush=True)
finally:
    capture('last')
    (output/'logcat.txt').write_bytes(adb('logcat','-d'))
