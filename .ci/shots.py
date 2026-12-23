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
            else: s.last=json.loads(s.d.decrypt(s.g[e['generation']],un(e['payload']))); out.append(s.last['text'])
        if es: call('POST',f"/chats/{c['id']}/receipt",s.t,{'message_id':es[-1]['id'],'read':True})
        return out
    def say(s,t,f=None):
        c=s.chat(); i=str(uuid.uuid4()); g=c['generation']
        call('POST',f"/chats/{c['id']}/messages",s.t,{'client_id':i,'generation':g,'payload':b64(s.d.encrypt(s.g[g],json.dumps({'id':i,'text':t,'sent_at':int(time.time()*1000),**({'file':f} if f else {})}).encode()))})
s_=s; DB=s.run('docker ps -q --filter ancestor=postgres:17-alpine',shell=True,capture_output=True,text=True).stdout.strip()
def db(q): return s.run(['docker','exec',DB,'psql','-U','postgres','-Atc',q],capture_output=True,text=True).stdout.strip()
bia=Bia(True)
adb('logcat','-c'); print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk'))
adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(6)
shot('0-entrada'); tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2); 
tap('Código'); typ(code('talles@exemplo.com')); time.sleep(3)
tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); tap('Começar a conversar'); time.sleep(3); shot('1-permissao'); tap('Allow')
tap('Nova conversa'); tap('Usuário da pessoa'); typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('segredo do bolo'); tap('Enviar'); time.sleep(3); shot('2-enviada')
print('NA FILA', db("select kind,generation,length(payload),position('segredo' in encode(payload,'escape')) from envelopes"))
print('BIA LEU',bia.read()); print('DEPOIS DE LER', db('select count(*) from envelopes'))



adb('shell','input','keyevent','4'); time.sleep(1); adb('shell','input','keyevent','4'); time.sleep(1)

import base64 as _b,os
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from PIL import Image, ImageDraw
def send_file(data,**f):
    k=os.urandom(32); i=str(uuid.uuid4()); n=os.urandom(12); c=bia.chat()['id']
    r=u.Request(API+f"/chats/{c}/files/{i}",method='PUT',data=n+AESGCM(k).encrypt(n,data,i.encode()),headers={'authorization':'Bearer '+bia.t,'content-type':'application/octet-stream'}); u.urlopen(r).read(); return dict(id=i,key=b64(k),**f)
im=Image.new('RGB',(1200,800),(245,138,107)); d=ImageDraw.Draw(im); d.rectangle([0,480,1200,800],fill=(122,35,80)); d.ellipse([650,180,930,460],fill=(255,243,214)); im.save('/tmp/a.jpg')
bia.say('Tudo certo por aí?'); bia.say('Olha isso',send_file(open('/tmp/a.jpg','rb').read(),type='photo',width=1200,height=800))
s_.run('ffmpeg -v error -y -f lavfi -i sine=440:d=6 -c:a aac -ac 1 /tmp/v.m4a',shell=True)
bia.say('',send_file(open('/tmp/v.m4a','rb').read(),type='audio',duration_ms=6000,waveform=[20,35,60,80,45,30,70,95,60,40,25,55,85,65,35,50,75,40,30,60,90,55,30,20])); time.sleep(4)
tap('Nova conversa'); tap('Talles (você)'); tap('Mensagem'); typ('Comprar cafe'); tap('Enviar'); adb('shell','input','keyevent','4'); time.sleep(.5); adb('shell','input','keyevent','4'); time.sleep(1); shot('3-lista')
tap('Bia Nogueira'); time.sleep(2); tap('Mensagem'); typ('Que lindo'); tap('Enviar'); adb('shell','input','keyevent','4'); time.sleep(1); bia.read(); time.sleep(1); shot('4-conversa')
tap('Olha isso'); shot('5-foto'); tap('Fechar foto'); adb('shell','input','keyevent','4'); time.sleep(1)
tap('Você'); shot('6-voce'); tap('Aparência'); time.sleep(1); shot('7-aparencia')
for n,(k,l) in enumerate([('algodao','Algodão'),('manga','Manga'),('vinho','Vinho')]):
    tap(l); time.sleep(1); shot(f'{8+3*n}-{k}-aparencia'); tap('Voltar'); tap('Conversas'); shot(f'{9+3*n}-{k}-lista'); tap('Bia Nogueira'); time.sleep(1); shot(f'{10+3*n}-{k}-conversa'); adb('shell','input','keyevent','4'); time.sleep(1); tap('Você'); tap('Aparência')
tap('Voltar'); adb('shell','am','force-stop','br.com.kobbo.phup'); adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(4); print('MANTEVE', True); shot('17-reaberto-vinho')
tap('Momentos'); shot('18-momentos'); adb('shell','input','keyevent','3'); time.sleep(1); adb('shell','input','swipe','500','1800','500','400','300'); time.sleep(2); shot('19-icone')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E'))
