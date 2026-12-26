import subprocess as s, re, time, os, xml.etree.ElementTree as ET
os.makedirs('shots', exist_ok=True)
def adb(*a): return s.run(['adb', *a], capture_output=True).stdout
def nodes():
    adb('shell', 'uiautomator', 'dump', '/sdcard/u.xml')
    try: return list(ET.fromstring(adb('shell', 'cat', '/sdcard/u.xml').decode()).iter('node'))
    except Exception: return []
def shot(n): time.sleep(1.5); open(f'shots/{n}.png', 'wb').write(adb('exec-out', 'screencap', '-p')); print('foto', n)
def tap(*labels, last=False):
    for _ in range(8):
        m = [e for e in nodes() if e.get('text') in labels or e.get('content-desc') in labels]
        if m:
            a, b, c, d = map(int, re.findall(r'\d+', m[-1 if last else 0].get('bounds')))
            adb('shell', 'input', 'tap', str((a + c) // 2), str((b + d) // 2)); time.sleep(1.5); return True
        time.sleep(1)
    print('NAO ACHEI', labels, [e.get('text') or e.get('content-desc') for e in nodes()][:60]); shot('erro-' + labels[0].replace(' ', '_'))
def start(chat=None):
    adb('shell', 'am', 'force-stop', PKG)
    adb('shell', 'am', 'start', '-W', '-n', PKG + '/.MainActivity', *(['--es', 'chat_id', chat] if chat else [])); time.sleep(5)
PKG = 'br.com.kobbo.phup'
adb('root'); time.sleep(3)
adb('shell', 'settings', 'put', 'global', 'hide_error_dialogs', '1')
adb('shell', 'settings', 'put', 'system', 'accelerometer_rotation', '0')
print(adb('install', '-r', '-g', 'demo.apk'))
adb('shell', 'settings', 'put', 'global', 'sysui_demo_allowed', '1')
def demo(*a): adb('shell', 'am', 'broadcast', '-a', 'com.android.systemui.demo', *a)
demo('-e', 'command', 'enter'); demo('-e', 'command', 'clock', '-e', 'hhmm', '0941')
demo('-e', 'command', 'battery', '-e', 'level', '100', '-e', 'plugged', 'false')
demo('-e', 'command', 'network', '-e', 'wifi', 'show', '-e', 'level', '4', '-e', 'fully', 'true')
demo('-e', 'command', 'network', '-e', 'mobile', 'hide'); demo('-e', 'command', 'notifications', '-e', 'visible', 'false')
start(); time.sleep(4); shot('home')
tap('Momentos'); shot('momentos')
tap('Você'); shot('voce')
tap('Idade e guardião'); shot('guardiao'); tap('Lia'); time.sleep(1); shot('aprovar')
start(); tap('Você'); tap('Aparência', 'Cores'); shot('cores')
start('bia'); shot('conversa'); tap('Chamada de voz', 'Ligar'); time.sleep(5); shot('chamada')
start('trilha'); shot('grupo')
start('novo'); shot('desconhecido'); tap('Conta desconhecida'); shot('perfil'); tap('Mais opções'); shot('opcoes'); tap('Denunciar', last=True); time.sleep(1)
tap('Risco a criança ou adolescente'); shot('denuncia')
open('shots/log.txt', 'wb').write(adb('logcat', '-d', '-s', 'AndroidRuntime:E'))
