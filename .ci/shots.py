import subprocess as s,re,time,os,json,uuid,urllib.request as u,xml.etree.ElementTree as ET
os.makedirs('shots',exist_ok=True); API='http://localhost:8080/v1'
def adb(*a): return s.run(['adb',*a],capture_output=True).stdout
def shot(n): time.sleep(1.5); open(f'shots/{n}.png','wb').write(adb('exec-out','screencap','-p'))
def nodes():
    adb('shell','uiautomator','dump','/sdcard/u.xml')
    try: return list(ET.fromstring(adb('shell','cat','/sdcard/u.xml').decode()).iter('node'))
    except Exception: return []
def tap(label,last=False):
    for _ in range(8):
        m=[e for e in nodes() if label in (e.get('text'),e.get('content-desc'))]
        if m:
            a,b,c,d=map(int,re.findall(r'\d+',m[-1 if last else 0].get('bounds'))); adb('shell','input','tap',str((a+c)//2),str((b+d)//2)); time.sleep(1.2); return
        time.sleep(1)
    print('NAO ACHEI',label); shot('erro-'+label.replace(' ','_'))
def typ(t): adb('shell','input','text',t.replace(' ','%s')); time.sleep(.8)
def call(m,p,tok='',b=None):
    r=u.Request(API+p,method=m,data=json.dumps(b).encode() if b is not None else None,headers={'content-type':'application/json','authorization':'Bearer '+tok})
    t=u.urlopen(r).read(); return json.loads(t) if t else None
def code(mail):
    time.sleep(.5)
    for _ in range(20):
        m=re.findall(re.escape(mail)+r': (\d{6})',open('server.log').read())
        if m: return m[-1]
        time.sleep(.5)

import sys,base64,threading; sys.path.insert(0,'.ci/bind'); from phup_crypto import Device
b64=lambda b: base64.b64encode(b).decode(); un=base64.b64decode
class Bia:
    def __init__(s,first):
        open('/tmp/n','a').write('x')
        s_.run(['docker','exec',DB,'psql','-U','postgres','-qc','delete from login_requests'])
        call('POST','/auth/code',b={'email':'bia@exemplo.com'}); time.sleep(.5)
        l=call('POST','/auth/verify',b={'email':'bia@exemplo.com','code':code('bia@exemplo.com')}); s.t=l['token']; s.uid=l['user']['id']
        if first: call('PUT','/me',s.t,{'name':'Bia Nogueira','username':'bia'})
        s.d=Device.create(s.uid,l['device_id']); s.g={}
        call('PUT','/keys',s.t,{'key_packages':[b64(k) for k in s.d.key_packages(5)],'last_resort':b64(s.d.last_resort_key_package())})
    def chat(s): return call('GET','/chats',s.t)[0]
    def read(s):
        c=s.chat(); s.peer=c['peer']['id']; out=[]
        es=call('GET',f"/chats/{c['id']}/messages",s.t)
        for e in es:
            if e['kind']=='welcome': g=s.d.join_group(un(e['payload']),s.peer); s.g[e['generation']]=g.id; s.key=g.peer_key
            else: out.append(json.loads(s.d.decrypt(s.g[e['generation']],un(e['payload'])))['text'])
        if es: call('POST',f"/chats/{c['id']}/receipt",s.t,{'message_id':es[-1]['id'],'read':True})
        return out
    def say(s,t):
        c=s.chat(); i=str(uuid.uuid4()); g=c['generation']
        call('POST',f"/chats/{c['id']}/messages",s.t,{'client_id':i,'generation':g,'payload':b64(s.d.encrypt(s.g[g],json.dumps({'id':i,'text':t,'sent_at':int(time.time()*1000)}).encode()))})
s_=s; DB=s.run('docker ps -q --filter ancestor=postgres:17-alpine',shell=True,capture_output=True,text=True).stdout.strip()
def db(q): return s.run(['docker','exec',DB,'psql','-U','postgres','-Atc',q],capture_output=True,text=True).stdout.strip()
bia=Bia(True)
adb('logcat','-c'); print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk'))
adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(6)
tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2); 
tap('Código'); typ(code('talles@exemplo.com')); time.sleep(3)
tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); tap('Começar a conversar'); time.sleep(3); shot('1-permissao'); tap('Allow')
tap('Nova conversa'); tap('Usuário da pessoa'); typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('segredo do bolo'); tap('Enviar'); time.sleep(3); shot('2-enviada')
print('NA FILA', db("select kind,generation,length(payload),position('segredo' in encode(payload,'escape')) from envelopes"))
print('BIA LEU',bia.read()); print('DEPOIS DE LER', db('select count(*) from envelopes'))

def wake(n):
    print(adb('shell','am','broadcast','-n','br.com.kobbo.phup/com.google.firebase.iid.FirebaseInstanceIdReceiver','-a','com.google.android.c2dm.intent.RECEIVE','--es','type','wake','--es','google.message_id',n).decode()[-90:])
def notes():
    d=adb('shell','dumpsys','notification','--noredact').decode(); print('NOTIFICACOES',re.findall(r'NotificationRecord\(\S+ pkg=br.com.kobbo.phup.*?tag=(\S+)',d), re.findall(r'android.text=\S+ \((.*?)\)',d)[:4])
adb('root'); time.sleep(4); adb('wait-for-device')
adb('shell','input','keyevent','4'); adb('shell','input','keyevent','3'); time.sleep(3); adb('shell','am','kill','br.com.kobbo.phup'); time.sleep(1)
print('PROCESSO', adb('shell','pidof','br.com.kobbo.phup'))
bia.say('Você viu o jogo?'); bia.say('Que virada!'); wake('m1'); time.sleep(8); notes()
print('FILA DEPOIS DO AVISO', db('select count(*) from envelopes'))
adb('shell','cmd','statusbar','expand-notifications'); shot('3-notificacao'); 
tap('Que virada!'); time.sleep(4); shot('4-aberta-pela-notificacao'); notes()
# tela bloqueada
adb('shell','settings','put','secure','lock_screen_allow_private_notifications','0'); adb('shell','locksettings','set-pin','1234')
adb('shell','input','keyevent','3'); time.sleep(2); adb('shell','input','keyevent','26'); time.sleep(2)
bia.say('Mensagem secreta'); wake('m2'); time.sleep(6); adb('shell','input','keyevent','224'); shot('5-tela-bloqueada')
adb('shell','input','keyevent','82'); time.sleep(1); adb('shell','input','text','1234'); adb('shell','input','keyevent','66'); time.sleep(2); adb('shell','locksettings','clear','--old','1234')
# sem rede
adb('shell','cmd','connectivity','airplane-mode','enable'); time.sleep(3); wake('m3'); time.sleep(18); notes()
adb('shell','cmd','statusbar','expand-notifications'); shot('6-sem-rede'); adb('shell','cmd','connectivity','airplane-mode','disable')
open('shots/log.txt','wb').write(adb('logcat','-d','-b','crash')+b'\n=====\n'+adb('logcat','-d','-s','AndroidRuntime:E','FirebaseMessaging:*','FirebaseApp:*'))
