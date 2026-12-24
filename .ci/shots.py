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
def place(la,lo): return dict(latitude=la,longitude=lo,accuracy=9.0,at=now())
def pos(p,l,pl,ended=False):
    x=os.urandom(12); c=p.chat(False)['id']; call('PUT',f"/chats/{c}/positions/{l['id']}",p.t,{'payload':b64(x+AESGCM(un(l['key'])).encrypt(x,json.dumps({'place':pl,'ended':ended}).encode(),l['id'].encode())),'seconds':800})
def seen(p,l):
    for q in call('GET','/positions',p.t):
        if q['id']==l['id']: r=un(q['payload']); o=json.loads(AESGCM(un(l['key'])).decrypt(r[:12],r[12:],l['id'].encode())); return round(o['place']['latitude'],4),round(o['place']['longitude'],4),o.get('ended',False),round((now()-o['place']['at'])/1000)
def geo(la,lo): adb('emu','geo','fix',str(lo),str(la))
def inchat():
    if not has('Anexar'): start()
    if not has('Anexar'): tap('Bia Nogueira'); time.sleep(2)
def left(): return db('select count(*) from files')
print('MANIFESTO',s.run("$(ls -d $ANDROID_HOME/build-tools/* | tail -1)/aapt2 dump badging release.apk | grep -E 'uses-|native|sdk'; ls -la release.apk",shell=True,capture_output=True,text=True).stdout)

# Arquivos
from io import BytesIO
pdf=BytesIO(); Image.new('RGB',(600,800),'white').save(pdf,'PDF'); pdf=pdf.getvalue()
big=os.urandom(12*1024*1024+77); open('/tmp/video da praia.mp4','wb').write(big); open('/tmp/orcamento.pdf','wb').write(pdf)
for f in ('video da praia.mp4','orcamento.pdf'): adb('push','/tmp/'+f,'/sdcard/Download/'+f)
tap('Bia Nogueira'); time.sleep(3)
attach(bia,pdf,'Contrato de aluguel assinado 2027.pdf'); attach(bia,big,'video.mp4'); attach(bia,b'MZ','app.apk'); time.sleep(5); shot('01-recebidos'); print('RESTAM (6 do video)',left())
tap('Baixar arquivo') if False else tap('video.mp4'); time.sleep(6); shot('02-baixado'); print('RESTAM (0)',left())
tap('app.apk'); shot('03-apk-nao-abre'); tap('Contrato de aluguel assinado 2027.pdf'); time.sleep(4); shot('04-pdf-aberto'); print('TOPO',adb('shell',"dumpsys activity activities | grep -m1 topResumed").decode()); inchat()
hold('video.mp4'); shot('05-opcoes'); tap('Salvar no celular'); time.sleep(3); shot('06-salvar'); tap('SAVE'); time.sleep(3); shot('07-voltou'); print('SALVO',adb('shell','ls -la /sdcard/Download/').decode()); inchat()
tap('Anexar'); shot('08-anexar'); tap('Arquivo'); time.sleep(4); shot('09-seletor'); tap('video da praia.mp4'); time.sleep(4); shot('10-confirmar'); tap('Enviar',True); time.sleep(.7); shot('11-subindo'); time.sleep(8); shot('12-subiu')
m=raw(bia); a=[x['attachment'] for x in m if x.get('attachment')]; print('ENVIADO',a and (a[-1]['name'],a[-1]['size'],a[-1]['parts'],fetch(bia,a[-1])==big))

# Localização da Bia
l=dict(id=str(uuid.uuid4()),key=b64(os.urandom(32))); la,lo=-23.5614,-46.6560
bia.say('Localização: x',False,location=dict(place=place(la,lo))); bia.say('Localização: x',False,location=dict(place=place(la,lo),until=now()+800000,**l)); time.sleep(25); shot('20-mapas-na-conversa')
tap('Ver no mapa') if False else tap('Localização em tempo real'); time.sleep(15); shot('21-mapa'); print('GL',adb('shell','dumpsys SurfaceFlinger | grep GLES').decode()[:300]); print('MAPA',adb('shell',"logcat -d | grep -iE 'mbgl|maplibre' | tail -25").decode()[-3500:])
for i in range(1,5): pos(bia,l,place(la+i*.0012,lo+i*.0012)); time.sleep(3)
shot('22-andou'); adb('shell','input','swipe','800','1500','300','1000','400'); time.sleep(2); shot('23-arrastou'); tap('Ir para a pessoa'); time.sleep(3); shot('24-centralizou')
pos(bia,l,place(la+.006,lo+.006),True); time.sleep(3); shot('25-encerrou'); back(); time.sleep(4); shot('26-conversa')

# A minha
geo(-23.5870,-46.6576); tap('Anexar'); tap('Localização'); time.sleep(2); shot('30-pede'); tap('Permitir a localização'); time.sleep(2); shot('31-android'); tap('While using the app'); geo(-23.5870,-46.6576); time.sleep(15); shot('32-escolher'); tap('15 minutos'); time.sleep(12); shot('33-mostrando')
m=raw(bia); print('CORPO',[ (x['text'],{k:v for k,v in x['location'].items() if k!='key'}) for x in m if x.get('location')]); mine=[x['location'] for x in m if x.get('location')][-1]
print('EM USO',seen(bia,mine)); geo(-23.5890,-46.6590); time.sleep(14); print('ANDOU (-23.589)',seen(bia,mine)); tap('Localização em tempo real',True); time.sleep(10); shot('34-meu-mapa'); back()
adb('shell','input','keyevent','3'); time.sleep(3); adb('shell','cmd','statusbar','expand-notifications'); time.sleep(2); shot('35-aviso'); adb('shell','cmd','statusbar','collapse')
geo(-23.5920,-46.6610); time.sleep(75); print('APP FECHADO (-23.592)',seen(bia,mine))
adb('shell','input','keyevent','223'); time.sleep(5); geo(-23.5950,-46.6630); time.sleep(75); print('TELA APAGADA (-23.595)',seen(bia,mine)); adb('shell','input','keyevent','224'); adb('shell','wm','dismiss-keyguard'); time.sleep(2)
adb('shell','cmd','statusbar','expand-notifications'); time.sleep(2); tap('Parar') if has('Parar') else tap('PARAR'); time.sleep(3); adb('shell','cmd','statusbar','collapse'); print('PAROU',seen(bia,mine)); print('SERVICO',adb('shell','dumpsys activity services br.com.kobbo.phup | grep -c LocationService').decode())
start(); inchat(); shot('36-encerrada')
# O Android encerra o app: na volta, continua de onde parou
tap('Anexar'); tap('Localização'); time.sleep(8); tap('1 hora'); time.sleep(5); m2=[x['location'] for x in raw(bia) if x.get('location')][-1]; adb('shell','am','force-stop','br.com.kobbo.phup'); time.sleep(2); geo(-23.6000,-46.6700); start(); time.sleep(15); print('VOLTOU (-23.6)',seen(bia,m2)); shot('37-voltou')
inchat()
tap('Parar'); time.sleep(3); print('PAROU PELA CONVERSA',seen(bia,m2)); shot('38-fim'); back(2); shot('39-lista')
# Versão da loja: só abre, contra o servidor de verdade
adb('uninstall','br.com.kobbo.phup'); print('LOJA',adb('install','release.apk')); start(); shot('90-versao-da-loja')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E')); print('Success FIM')
