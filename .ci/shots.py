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


import sys,base64; sys.path.insert(0,'.ci/bind'); from phup_crypto import Device,Invitee
b64=lambda b: base64.b64encode(b).decode(); un=base64.b64decode
DB=s.run('docker ps -q --filter ancestor=postgres:17-alpine',shell=True,capture_output=True,text=True).stdout.strip()
def db(q): return s.run(['docker','exec',DB,'psql','-U','postgres','-Atc',q],capture_output=True,text=True).stdout.strip()
KEYS={}
class P:
    """Outra pessoa, com a mesma criptografia do app."""
    def __init__(p,user,name):
        db('delete from login_requests'); m=user+'@exemplo.com'
        call('POST','/auth/code',b={'email':m}); time.sleep(.5)
        l=call('POST','/auth/verify',b={'email':m,'code':code(m)}); p.t=l['token']; p.uid=l['user']['id']; p.g={}; p.after={}
        call('PUT','/me',p.t,{'name':name,'username':user}); p.d=Device.create(p.uid,l['device_id'])
        call('PUT','/keys',p.t,{'key_packages':[b64(k) for k in p.d.key_packages(9)],'last_resort':b64(p.d.last_resort_key_package())})
    def chat(p,group): return [c for c in call('GET','/chats?groups=true',p.t) if c['group']==group][0]
    def read(p,group=True):
        c=p.chat(group); out=[]; es=call('GET',f"/chats/{c['id']}/messages?after={p.after.get(c['id'],0)}",p.t)
        for e in es:
            k=(c['id'],e['generation'])
            if e['kind']=='welcome': gr=p.d.join_group(un(e['payload']),e['sender_id'],not group); p.g[k]=gr.id; KEYS.update({m.user_id:m.key for m in gr.members})
            else:
                o=p.d.decrypt(p.g[k],un(e['payload'])); assert o.sender==e['sender_id']; b=json.loads(o.plaintext); out.append((b.get('event'),b['text'],b.get('title')))
        if es: p.after[c['id']]=es[-1]['id']; call('POST',f"/chats/{c['id']}/receipt",p.t,{'message_id':es[-1]['id'],'read':True})
        return out
    def say(p,t,group=True,**x):
        p.read(group); c=p.chat(group); i=str(uuid.uuid4()); g=c['generation']
        if not c['ready']:
            r=call('POST',f"/chats/{c['id']}/claim",p.t,{}); n=p.d.create_group([Invitee(user_id=m['user_id'],key_package=un(m['key_package'])) for m in r['members']]); g=r['generation']
            call('POST',f"/chats/{c['id']}/group",p.t,{'client_id':str(uuid.uuid4()),'generation':g,'welcome':b64(n.welcome)}); p.g[(c['id'],g)]=n.group.id
        call('POST',f"/chats/{c['id']}/messages",p.t,{'client_id':i,'generation':g,'payload':b64(p.d.encrypt(p.g[(c['id'],g)],json.dumps({'id':i,'text':t,'sent_at':int(time.time()*1000),**x}).encode()))})
def back(n=1):
    for _ in range(n): adb('shell','input','keyevent','4'); time.sleep(1)

import subprocess
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from PIL import Image, ImageDraw
def hold(label):
    for _ in range(8):
        m=[e for e in nodes() if label in (e.get('text'),e.get('content-desc'))]
        if m:
            a,b,c,d=map(int,re.findall(r'\d+',m[0].get('bounds'))); x,y=str((a+c)//2),str((b+d)//2); adb('shell','input','swipe',x,y,x,y,'900'); time.sleep(1.5); return
        time.sleep(1)
    print('NAO ACHEI (segurar)',label); shot('erro-'+label.replace(' ','_'))
def has(t): return any(t in (e.get('text') or '') or t in (e.get('content-desc') or '') for e in nodes())
def pick():
    time.sleep(3)
    for _ in range(8):
        m=[e for e in nodes() if re.match(r'(Photo taken|Media item|Photo)',e.get('content-desc') or '')]
        if m:
            a,b,c,d=map(int,re.findall(r'\d+',m[0].get('bounds'))); adb('shell','input','tap',str((a+c)//2),str((b+d)//2)); time.sleep(3); return
        time.sleep(1)
    print('SEM FOTO NO SELETOR'); shot('erro-seletor')
def face(name,bg,skin,hair,size=(900,1200)):
    w,h=size; im=Image.new('RGB',size,bg); d=ImageDraw.Draw(im); d.ellipse([w*.24,h*.24,w*.76,h*.66],fill=hair); d.ellipse([w*.3,h*.3,w*.7,h*.66],fill=skin); d.ellipse([w*.15,h*.68,w*.85,h*1.2],fill=(21,80,200))
    for x in (.42,.56): d.ellipse([w*x,h*.45,w*(x+.03),h*.47],fill=(20,20,30))
    d.arc([w*.42,h*.48,w*.58,h*.57],20,160,fill=(20,20,30),width=8); im.save(name); return im
def small(im,n):
    w,h=im.size; k=min(w,h); im.crop(((w-k)//2,(h-k)//2,(w+k)//2,(h+k)//2)).resize((320,320)).save(n,quality=80); return b64(open(n,'rb').read())
def sfile(p,data,group,**f):
    k=os.urandom(32); i=str(uuid.uuid4()); n=os.urandom(12); c=p.chat(group)['id']
    u.urlopen(u.Request(API+f"/chats/{c}/files/{i}",method='PUT',data=n+AESGCM(k).encrypt(n,data,i.encode()),headers={'authorization':'Bearer '+p.t,'content-type':'application/octet-stream'})).read(); return dict(id=i,key=b64(k),**f)
def start(): adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(6)
now=lambda: int(time.time()*1000)
bia=P('bia','Bia Nogueira'); caio=P('caio','Caio Duarte')

adb('root'); time.sleep(3); adb('shell','settings','put','global','hide_error_dialogs','1'); tap('Wait') if has('Wait') else None; adb('logcat','-c'); print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk')); start()
def login():
    db('delete from login_requests'); tap('E-mail'); typ('talles@exemplo.com'); back(); shot('01-entrar'); tap('Tenho 13 anos ou mais e aceito os termos de uso e a política de privacidade'); tap('Receber código'); time.sleep(2); tap('Código'); typ(code('talles@exemplo.com')); time.sleep(4)
login(); tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); tap('Começar a conversar'); time.sleep(3); tap('Allow')
tap('Nova conversa'); tap('Usuário da pessoa'); typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('historico importante'); tap('Enviar'); time.sleep(3); print('BIA',bia.read(False)); bia.say('Anotado!',False); time.sleep(2); back(2)

def raw(p):
    c=p.chat(False); out=[]
    for e in call('GET',f"/chats/{c['id']}/messages?after={p.after.get(c['id'],0)}",p.t):
        k=(c['id'],e['generation'])
        if e['kind']=='welcome': p.g[k]=p.d.join_group(un(e['payload']),e['sender_id'],True).id
        else: out.append(json.loads(p.d.decrypt(p.g[k],un(e['payload'])).plaintext))
        p.after[c['id']]=e['id']; call('POST',f"/chats/{c['id']}/receipt",p.t,{'message_id':e['id'],'read':True})
    return out



import hashlib
def part(i,j): return i if j==0 else str(uuid.UUID(bytes=hashlib.md5(f"{i}/{j}".encode()).digest(),version=3))
PART=2*1024*1024
def attach(p,data,name,group=False):
    k=os.urandom(32); i=str(uuid.uuid4()); c=p.chat(group)['id']; n=max(1,-(-len(data)//PART))
    for j in range(n):
        d=data[j*PART:(j+1)*PART]; q=part(i,j); x=os.urandom(12)
        u.urlopen(u.Request(API+f"/chats/{c}/files/{q}",method='PUT',data=x+AESGCM(k).encrypt(x,d,q.encode()),headers={'authorization':'Bearer '+p.t,'content-type':'application/octet-stream'})).read()
    p.say('Arquivo: '+name,group,attachment=dict(type='file',id=i,key=b64(k),name=name,size=len(data),parts=n))
def fetch(p,a):
    c=p.chat(False)['id']; out=b''
    for j in range(a['parts']):
        q=part(a['id'],j); r=u.urlopen(u.Request(API+f"/chats/{c}/files/{q}",headers={'authorization':'Bearer '+p.t})).read(); out+=AESGCM(un(a['key'])).decrypt(r[:12],r[12:],q.encode())
    return out

print('Success COMECO')
import math,wave
def say(p,t,**x): p.say(t,False,**x)
# Bia com a foto de perfil, seis fotos, dois áudios, dois arquivos e um grupo em comum
im=face('bia.jpg',(255,200,170),(240,190,160),(90,50,30)); say(bia,'',event='profile',photo=small(im,'b.jpg'),photo_at=now())
W=[8,20,45,70,55,30,62,88,40,22,35,60,77,50,28,14,33,58,72,44,25,18,40,66,52,30,12,8,26,48,60,34,20,10]
def photo(p,i,cor):
    n=f'f{i}.jpg'; im=Image.new('RGB',(900,1100),cor); d=ImageDraw.Draw(im); d.ellipse([150,250,750,850],fill=(255,255,255)); d.rectangle([380,480,520,620],fill=(18,58,122)); im.save(n,quality=80)
    say(p,'',file=sfile(p,open(n,'rb').read(),False,type='photo',width=900,height=1100))
w=wave.open('a.wav','wb'); w.setparams((1,2,16000,0,'NONE','')); w.writeframes(b''.join(int(9000*math.sin(i*.17)).to_bytes(2,'little',signed=True) for i in range(16000*12))); w.close(); s.run('ffmpeg -y -loglevel error -i a.wav a.m4a',shell=True)
def audio(p): say(p,'',file=sfile(p,open('a.m4a','rb').read(),False,type='audio',duration_ms=12000,waveform=W))
tap('Bia Nogueira'); time.sleep(2); tap('Mensagem'); 
back(1); tap('Bia Nogueira'); time.sleep(3); shot('01-vazio'); tap('Áudios'); shot('02-vazio-audios'); back()
for i,c in enumerate([(191,221,251),(255,122,89),(18,58,122),(255,210,120),(120,200,170),(159,201,244),(200,160,230)]): photo(bia,i,c)
audio(bia); audio(bia)
pdf=b'%PDF-1.4 teste '*900
attach(bia,pdf,'Contrato de aluguel assinado 2027.pdf'); attach(bia,b'x'*4000,'planilha.xlsx'); attach(bia,os.urandom(12*1024*1024),'video da praia.mp4'); time.sleep(8); back(3)
start(); tap('Nova conversa'); tap('Novo grupo'); time.sleep(1); tap('Nome do grupo'); typ('Viagem'); back(); tap('Bia Nogueira',True); shot('03-grupo'); tap('Criar grupo'); time.sleep(4); shot('04-grupo'); back(3); start()
tap('Bia Nogueira'); time.sleep(3); tap('Bia Nogueira'); time.sleep(3); shot('05-perfil')
def swipe(a=1700,b=700): adb('shell','input','swipe','500',str(a),'500',str(b),'500'); time.sleep(1.5)
swipe(); shot('06-rolou'); swipe(); shot('07-fotos-fim'); swipe(700,2000); swipe(700,2000)
tap('Áudios'); swipe(); shot('08-audios'); tap('Ouvir áudio'); shot('09-tocando'); tap('Arquivos'); shot('10-arquivos'); tap('video da praia.mp4'); time.sleep(6); shot('11-baixou'); tap('Grupos'); shot('12-grupos'); tap('Viagem'); time.sleep(3); shot('13-abriu-grupo'); back(2); start()
tap('Bia Nogueira'); time.sleep(3); tap('Bia Nogueira'); time.sleep(3)
tap('Comparar'); shot('14-comparar')
n=' '.join(x for e in nodes() for x in [e.get('text') or ''] if re.match(r'\d{5}  ',x)).split()
def bia_code():
    c=bia.chat(False); me=[m for m in c['members'] if m['id']!=bia.uid][0]['id'] if 'members' in c else c['peer']['id']
    return bia.d.safety_number(me,KEYS[me]).split()
try: print('CODIGO IGUAL DOS DOIS LADOS',n==bia_code(),len(n))
except Exception as x: print('CODIGO',repr(x),bia.chat(False),n)
tap('Fechar'); tap('Mais opções'); shot('15-menu'); tap('Bloquear'); time.sleep(1); shot('16-bloquear'); tap('Bloquear',True); time.sleep(3); shot('17-bloqueada'); tap('Mais opções'); shot('18-menu-bloqueada'); tap('Desbloquear'); time.sleep(1); tap('Desbloquear',True); time.sleep(3)
tap('Ver foto') if has('Ver foto') else None
adb('shell','settings','put','system','accelerometer_rotation','0'); adb('shell','settings','put','system','user_rotation','1'); time.sleep(4); shot('19-deitado'); adb('shell','settings','put','system','user_rotation','0'); time.sleep(3)
adb('shell','settings','put','system','font_scale','1.5'); time.sleep(4); shot('20-letra-grande'); swipe(); shot('21-letra-grande-abas'); adb('shell','settings','put','system','font_scale','1.0'); time.sleep(3)
back(4); start(); tap('Você'); time.sleep(1); tap('Aparência'); time.sleep(1); tap('Algodão'); time.sleep(1); back(); tap('Conversas'); tap('Bia Nogueira'); time.sleep(2); tap('Bia Nogueira'); time.sleep(3); shot('22-algodao'); back(3); start()
# Caio sem foto e sem mensagem; depois a conversa comigo
tap('Nova conversa'); tap('Usuário da pessoa'); typ('caio'); tap('Abrir conversa',True); time.sleep(3); tap('Caio Duarte'); time.sleep(3); shot('23-sem-codigo'); back(1); tap('Mensagem'); typ('oi'); tap('Enviar'); time.sleep(3); back(); tap('Caio Duarte'); time.sleep(3); shot('24-sem-foto'); back(3); start()
tap('Nova conversa'); time.sleep(1); shot('25-nova'); [tap(e.get('text')) for e in nodes() if '(você)' in (e.get('text') or '')][:1]; time.sleep(3); [tap(e.get('text')) for e in nodes() if '(você)' in (e.get('text') or '')][:1]; time.sleep(3); shot('26-recados'); tap('Mais opções'); shot('27-menu-recados')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E')); print('Success FIM')
