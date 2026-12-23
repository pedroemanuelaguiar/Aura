import subprocess,re,time,sys,json
import xml.etree.ElementTree as ET
def sh(c,t=120): 
    r=subprocess.run(['adb','shell',c],capture_output=True,text=True,timeout=t); return r.stdout+r.stderr
def adb(*a): 
    r=subprocess.run(['adb',*a],capture_output=True,text=True); print(a,(r.stdout+r.stderr).strip()[-300:]); return r
n=0
def shot(l):
    global n; n+=1
    open(f'shots/{n:02}-{l}.png','wb').write(subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout)
def nodes():
    for _ in range(5):
        sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml'); x=sh('cat /sdcard/u.xml')
        try: return [(e.get('text') or e.get('content-desc') or '',list(map(int,re.findall(r'\d+',e.get('bounds'))))) for e in ET.fromstring(x[x.index('<?xml'):]).iter('node')]
        except Exception: time.sleep(2)
    return []
def tap(rx,scroll=0,must=True):
    for k in range(scroll+3):
        for t,b in nodes():
            if re.fullmatch(rx,t.strip(),re.I) and b[2]>b[0] and b[3]-b[1]>8 and (not scroll or b[3]<H*.8):
                sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); print('tap',t); time.sleep(3); return True
        if scroll: sh(f'input swipe {W//2} {H*7//10} {W//2} {H*3//10} 300')
        time.sleep(2)
    shot('faltou'); print('NAO ACHOU',rx,[t for t,_ in nodes() if t][:60])
    if must: print(subprocess.run('adb logcat -d | grep -iE "farmandoaura|AndroidRuntime|chromium" | tail -40',shell=True,capture_output=True,text=True).stdout); sys.exit(1)
def texts(): return [t for t,_ in nodes() if t]
def ls(): return sh('ls -la /sdcard/Download/')
def start():
    sh('am force-stop com.pedro.farmandoaura; am start -n com.pedro.farmandoaura/.MainActivity'); time.sleep(10)
W,H=map(int,re.findall(r'(\d+)x(\d+)',sh('wm size'))[-1]); print(W,H)
sh('settings put global window_animation_scale 0')
print('API',sh('getprop ro.build.version.sdk'))
print('=== VERSAO 13 (atual)'); adb('install','old.apk'); start()
tap('Plano'); tap('Exportar backup',30); shot('v13-export'); print([t for t in texts() if 'ackup' in t]); print(ls())
sh('rm -f /sdcard/Download/farmando*')
print('=== ATUALIZACAO por cima'); r=adb('install','-r','new.apk'); assert 'Success' in r.stdout
start(); tap('Plano'); tap('Enviar backup',30); time.sleep(3); print('ENVIAR:',texts()[:25]); shot('enviar'); sh('input keyevent 4'); time.sleep(3)
print('DADOS MANTIDOS:',[t for t in texts() if 'ltimo backup' in t]); tap('Exportar backup',30); time.sleep(4); print('SALVAR:',texts()[:25])
t=sh("dumpsys activity activities | grep -iE 'ResumedActivity'"); print(t)
tap('save|salvar'); time.sleep(1); shot('salvo'); print([t for t in texts() if 'ackup' in t]); print(ls())
c=sh('cat /sdcard/Download/farmando*.json'); d=json.loads(c); print('JSON OK',list(d),len(c)); assert d['app']=='farmando-aura'
print(subprocess.run('adb logcat -d | grep -iE "FATAL|farmandoaura.*(Exception|denial)" | tail -20',shell=True,capture_output=True,text=True).stdout)
