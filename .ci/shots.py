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
tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2); 
tap('Código'); typ(code('talles@exemplo.com')); time.sleep(3)
tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); tap('Começar a conversar'); time.sleep(3); shot('1-permissao'); tap('Allow')
tap('Nova conversa'); tap('Usuário da pessoa'); typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('segredo do bolo'); tap('Enviar'); time.sleep(3); shot('2-enviada')
print('NA FILA', db("select kind,generation,length(payload),position('segredo' in encode(payload,'escape')) from envelopes"))
print('BIA LEU',bia.read()); print('DEPOIS DE LER', db('select count(*) from envelopes'))



import os,struct,math,wave
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from PIL import Image, ImageDraw
def raw(m,path,body=None):
    r=u.Request(API+path,method=m,data=body,headers={'authorization':'Bearer '+bia.t,'content-type':'application/octet-stream'}); return u.urlopen(r).read()
def fetch():
    f=bia.last['file']; c=bia.chat()['id']; d=raw('GET',f"/chats/{c}/files/{f['id']}"); 
    return f, d, AESGCM(un(f['key'])).decrypt(d[:12],d[12:],f['id'].encode())
def send_file(data,**f):
    k=os.urandom(32); i=str(uuid.uuid4()); n=os.urandom(12); c=bia.chat()['id']
    raw('PUT',f"/chats/{c}/files/{i}",n+AESGCM(k).encrypt(n,data,i.encode())); return dict(id=i,key=b64(k),**f)
def pic(name,w,h,c1,c2):
    im=Image.new('RGB',(w,h)); d=ImageDraw.Draw(im)
    for y in range(h): d.line([(0,y),(w,y)],fill=tuple(int(a+(b-a)*y/h) for a,b in zip(c1,c2)))
    d.ellipse([w*.55,h*.2,w*.8,h*.2+w*.25],fill=(255,243,214)); ex=im.getexif(); ex[0x010F]='SEGREDO-EXIF'; im.save(name,quality=90,exif=ex)
pic('/tmp/a.jpg',1200,900,(245,138,107),(122,35,80)); pic('/tmp/b.jpg',3000,4000,(143,201,217),(31,80,92))
f=send_file(open('/tmp/a.jpg','rb').read(),type='photo',width=1200,height=900); bia.say('Olha esse fim de tarde',f)
s_.run('ffmpeg -v error -y -f lavfi -i sine=440:d=6 -c:a aac -ac 1 /tmp/v.m4a',shell=True)
v=send_file(open('/tmp/v.m4a','rb').read(),type='audio',duration_ms=6000,waveform=[20,35,60,80,45,30,70,95,60,40,25,55,85,65,35,50,75,40,30,60,90,55,30,20]); bia.say('',v)
time.sleep(5); print('ARQUIVOS NO SERVIDOR APOS DOWNLOAD', db('select count(*) from files')); adb('shell','input','keyevent','4'); time.sleep(1); shot('1-recebidos')
tap('Ouvir áudio'); time.sleep(1); shot('2-tocando'); tap('Foto') if False else None
n=[e for e in nodes() if e.get('content-desc')=='Olha esse fim de tarde']; print('FOTO', len(n)); tap('Olha esse fim de tarde'); shot('3-tela-cheia'); tap('Fechar foto')
# enviar da galeria
adb('push','/tmp/b.jpg','/sdcard/Pictures/b.jpg'); adb('shell','am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Pictures/b.jpg'); time.sleep(4)
tap('Anexar'); shot('4-anexar'); tap('Galeria'); time.sleep(5); shot('5-galeria')
m=[e for e in nodes() if (e.get('content-desc') or '').startswith('Photo taken')]; print('GALERIA', len(m))
if m:
    a_,b_,c_,d_=map(int,re.findall(r'\d+',m[0].get('bounds'))); adb('shell','input','tap',str((a_+c_)//2),str((b_+d_)//2)); time.sleep(4)
    tap('Legenda'); typ('Da serra'); shot('6-legenda'); tap('Enviar foto'); time.sleep(5); shot('7-enviada')
    print('BIA LEU',bia.read()); f,d,plain=fetch(); im=Image.open(__import__('io').BytesIO(plain)); print('FOTO ABERTA',im.size,f['width'],f['height'],len(plain),'EXIF' , b'SEGREDO' in plain, 'LEGIVEL NO SERVIDOR', d[:3]==plain[:3])
# gravar
tap('Gravar áudio'); time.sleep(2); shot('8-permissao'); tap('While using the app'); time.sleep(4); shot('9-gravando'); tap('Enviar'); time.sleep(5); shot('10-audio-enviado')
print('BIA LEU',bia.read(), {k:v for k,v in bia.last['file'].items() if k!='key'}); f,d,plain=fetch(); open('/tmp/r.m4a','wb').write(plain); print(s_.run('ffprobe -v error -show_entries format=duration,format_name /tmp/r.m4a',shell=True,capture_output=True,text=True).stdout)
tap('Gravar áudio'); time.sleep(2); tap('Apagar gravação'); time.sleep(1); print('APAGOU', any(e.get('text')=='Mensagem' for e in nodes()))
adb('shell','input','keyevent','4'); time.sleep(2); shot('11-lista')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E'))
