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
            if e['kind']=='welcome': p.g[k]=p.d.join_group(un(e['payload']),e['sender_id'],not group).id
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

adb('root'); time.sleep(3); adb('logcat','-c'); print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk')); start()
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


# Digitando
import socket
def ws(p):
    k=socket.create_connection(('localhost',8080)); k.sendall(f"GET /v1/ws HTTP/1.1\r\nHost: localhost\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {b64(os.urandom(16))}\r\nSec-WebSocket-Version: 13\r\nAuthorization: Bearer {p.t}\r\n\r\n".encode()); k.recv(2000); return k
def digita(k,cid):
    d=json.dumps({'type':'typing','chat_id':cid}).encode(); m=os.urandom(4); k.sendall(bytes([0x81,0x80|len(d)])+m+bytes(x^m[i%4] for i,x in enumerate(d)))
k=ws(bia); cid=bia.chat(False)['id']; digita(k,cid); time.sleep(.6); [open(f'shots/00-lista-{i}.png','wb').write(adb('exec-out','screencap','-p')) for i in range(3)]
tap('Bia Nogueira'); time.sleep(5); digita(k,cid); time.sleep(.6); [open(f'shots/00-conversa-{i}.png','wb').write(adb('exec-out','screencap','-p')) for i in range(3)]; time.sleep(5); shot('00-parou'); digita(k,cid); time.sleep(1); bia.say('Pronto, escrevi',False); time.sleep(1); shot('00-chegou'); back(); k.close()
# Denunciar e bloquear
bia.say('Quer ganhar dinheiro facil?',False); bia.say('Clica no meu link',False); time.sleep(2)
tap('Bia Nogueira'); time.sleep(1); hold('Clica no meu link'); shot('02-opcoes'); tap('Denunciar'); time.sleep(1); tap('Spam ou golpe'); shot('03-denunciar-mensagem'); tap('Bloquear também'); adb('shell','input','swipe','540','1900','540','700','300'); time.sleep(1); shot('04-denuncia-fim'); tap('Enviar denúncia'); time.sleep(2)
print('DENUNCIA',db("select reason,messages from reports"))
tap('Bia Nogueira'); time.sleep(1); shot('05-perfil'); tap('Bloquear'); tap('Bloquear',True); time.sleep(2); shot('06-perfil-bloqueada'); back(); shot('07-conversa-bloqueada'); print('BLOQUEIO',db('select count(*) from blocks'))
bia.say('voce me bloqueou?',False); time.sleep(3); print('CHEGOU BLOQUEADA?',has('voce me bloqueou'))
back(); tap('Você'); shot('08-voce'); tap('Privacidade'); shot('09-privacidade'); tap('Desbloquear'); time.sleep(2); shot('10-desbloqueada'); print('BLOQUEIO',db('select count(*) from blocks')); back(); tap('Conversas'); tap('Bia Nogueira')
bia.say('Desculpa, prometo parar',False); time.sleep(3); print('VOLTOU',has('Desculpa, prometo parar')); tap('Mensagem'); typ('tudo bem'); tap('Enviar'); time.sleep(3); print('BIA',bia.read(False)); back()
# A outra pessoa exclui a conta
call('DELETE','/account',bia.t); time.sleep(3); shot('11-excluiu'); back(); shot('12-lista')
# Excluir a minha
tap('Você'); tap('Privacidade'); tap('Excluir conta'); shot('13-excluir'); tap('Excluir para sempre'); time.sleep(4); shot('14-excluida'); print('USUARIOS',db("select coalesce(email,'-'),coalesce(username,'-'),name from users"))
adb('shell','am','force-stop','br.com.kobbo.phup'); start(); print('REABRE NA ENTRADA',has('E-mail'))

# Versão da loja: só abre, contra o servidor de verdade
adb('uninstall','br.com.kobbo.phup'); print('LOJA',adb('install','release.apk')); start(); shot('15-versao-da-loja'); print('TRAVOU',adb('logcat','-d','-s','AndroidRuntime:E').decode()[-600:])

# Imagens da loja, com dados fictícios
adb('uninstall','br.com.kobbo.phup'); print(adb('install','demo.apk'))
adb('shell','settings','put','global','sysui_demo_allowed','1')
for c in ('enter','clock -e hhmm 0941','battery -e level 100 -e plugged false','network -e wifi show -e level 4 -e fully true','network -e mobile hide','notifications -e visible false'): adb('shell','am broadcast -a com.android.systemui.demo -e command '+c)
adb('shell','cmd','locale','set-app-locales','br.com.kobbo.phup','--locales','pt-BR'); start(); tap('Allow') if has('Allow') else None
shot('loja-1'); tap('Bia Nogueira'); time.sleep(2); shot('loja-2'); back(); tap('Trilha de domingo'); time.sleep(2); shot('loja-3'); back(); tap('Momentos'); shot('loja-4'); tap('Chamadas'); shot('loja-5'); tap('Você'); tap('Aparência'); shot('loja-6'); back(); tap('Conversas'); tap('Bia Nogueira'); tap('Chamada de voz'); time.sleep(4); shot('loja-7')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E'))
