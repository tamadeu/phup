import subprocess as s,re,time,os,xml.etree.ElementTree as ET
os.makedirs('shots',exist_ok=True)
def adb(*a,**k): return s.run(['adb',*a],capture_output=True,**k).stdout
def shot(n):
    time.sleep(2); open(f'shots/{n}.png','wb').write(adb('exec-out','screencap','-p'))
def tap(label,last=False):
    for _ in range(4):
        adb('shell','uiautomator','dump','/sdcard/u.xml'); x=adb('shell','cat','/sdcard/u.xml').decode()
        try: m=[e for e in ET.fromstring(x).iter('node') if label in (e.get('text'),e.get('content-desc'))]
        except Exception: m=[]
        if m:
            a,b,c,d=map(int,re.findall(r'\d+',m[-1 if last else 0].get('bounds'))); adb('shell','input','tap',str((a+c)//2),str((b+d)//2)); time.sleep(1.5); return
        time.sleep(1)
    print('nao achei',label)
adb('logcat','-c')
print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk'))
adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(6); shot('1-conversas')
adb('shell','input','swipe','500','1500','500','1330','600'); shot('2-rolagem')
tap('Momentos'); shot('3-momentos'); tap('Chamadas',True); shot('4-chamadas'); tap('Você'); shot('5-voce')
tap('Conversas'); tap('Bia Nogueira'); shot('6-conversa')
tap('Mensagem'); adb('shell','input','text','Levo%ssim'); shot('7-teclado'); tap('Enviar'); time.sleep(3); shot('8-resposta')
adb('shell','input','keyevent','4'); time.sleep(1); tap('Chamada de voz'); shot('9-ligacao')
open('shots/log.txt','wb').write(adb('logcat','-d','-b','crash')+adb('logcat','-d','*:E')[-6000:])
