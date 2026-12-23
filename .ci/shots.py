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

adb('logcat','-c'); print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk')); start()
def login():
    db('delete from login_requests'); tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2); tap('Código'); typ(code('talles@exemplo.com')); time.sleep(4)
login(); tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); tap('Começar a conversar'); time.sleep(3); tap('Allow')
tap('Nova conversa'); tap('Usuário da pessoa'); typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('historico importante'); tap('Enviar'); time.sleep(3); print('BIA',bia.read(False)); bia.say('Anotado!',False); time.sleep(2); back(2)

caio2=caio
def moment(p,im,cap,mins=0):
    import io; b=io.BytesIO(); im.save(b,'JPEG'); k=os.urandom(32); i=str(uuid.uuid4()); n=os.urandom(12)
    u.urlopen(u.Request(API+f"/moments/{i}",method='PUT',data=n+AESGCM(k).encrypt(n,b.getvalue(),i.encode()),headers={'authorization':'Bearer '+p.t,'content-type':'application/octet-stream'})).read()
    p.read(False); c=p.chat(False); g=c['generation']; m=str(uuid.uuid4()); at=now()-mins*60000
    call('POST',f"/chats/{c['id']}/messages",p.t,{'client_id':m,'generation':g,'silent':True,'payload':b64(p.d.encrypt(p.g[(c['id'],g)],json.dumps({'id':m,'text':cap,'sent_at':at,'event':'moment','target':i,'moment':{'type':'photo','id':i,'key':b64(k),'width':im.width,'height':im.height}}).encode()))}); return i
def praia(c,d):
    im=Image.new('RGB',(900,1400),c); q=ImageDraw.Draw(im); q.rectangle([0,900,900,1400],fill=d); q.ellipse([480,300,760,580],fill=(255,243,214)); return im
start(); tap('Nova conversa'); tap('Usuário da pessoa'); typ('caio'); tap('Abrir conversa',True); time.sleep(3); tap('Mensagem'); typ('oi caio'); tap('Enviar'); time.sleep(3); back(2); caio.read(False)
im=praia((255,182,39),(47,111,126)); im.save('/tmp/m.jpg'); adb('push','/tmp/m.jpg','/sdcard/Pictures/m.jpg'); adb('shell','content','call','--uri','content://media','--method','scan_volume','--arg','external_primary')
tap('Momentos'); shot('1-vazio'); tap('Novo momento'); tap('Galeria'); pick(); shot('2-previa'); print('VAI PARA 2',has('Vai para 2 pessoas')); tap('Escolher'); shot('3-quem-ve'); back(); tap('Legenda'); typ('Fim de tarde'); back(); tap('Publicar momento'); time.sleep(4); shot('4-publicado')
for p in (bia,caio):
    r=p.read(False); print('RECEBEU',[x[0] for x in r])
mid=db('select id from moments'); print('NO SERVIDOR',mid)
cs=[c for c in call('GET','/chats?groups=true',bia.t) if not c['group']][0]; bia.say('',False,event='moment_seen',target=mid); time.sleep(2)
moment(bia,praia((245,138,107),(122,35,80)),'Olha esse mar',12); moment(bia,praia((143,201,217),(47,111,126)),'',5); moment(caio,praia((217,203,239),(122,35,80)),'Serra',40); time.sleep(4); shot('5-novidades'); print('PONTO',has('Há novidades'))
tap('Bia'); time.sleep(.3); adb('shell','input','swipe','600','1200','600','1200','2500') if False else None; open('shots/6-aberto.png','wb').write(adb('exec-out','screencap','-p')); time.sleep(4); shot('6b-segundo'); time.sleep(12); shot('7-depois'); print('CHEGOU AO FIM',has('Já vistos'),'SEM PONTO',not has('Há novidades')); print('BIA SOUBE',[x[0] for x in bia.read(False)],'CAIO SOUBE',[x[0] for x in caio.read(False)])
tap('Seu momento'); shot('8-meu'); 
tap('1 pessoa viu'); time.sleep(1); shot('9-quem-viu'); back(); time.sleep(6); tap('Seu momento') if has('Seu momento') else None; adb('shell','input','tap','864','230'); time.sleep(1); shot('10-apagar'); tap('Apagar',True); time.sleep(3); shot('11-apagado'); print('SERVIDOR DEPOIS',db('select count(*) from moments where id=\''+mid+'\''),'CAIO',[x[0] for x in caio.read(False)])
tap('Conversas'); shot('12-lista'); print('SEM NAO LIDAS',not has('Não lidas'))
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E'))
