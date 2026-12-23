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
adb('logcat','-c'); print('0.7',adb('install','-r','/tmp/velho.apk')); start()
tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2); tap('Código'); typ(code('talles@exemplo.com')); time.sleep(3)
tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); tap('Começar a conversar'); time.sleep(3); tap('Allow')
tap('Nova conversa'); tap('Usuário da pessoa'); typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('mensagem da versao antiga'); tap('Enviar'); time.sleep(3); print('BIA A DOIS',bia.read(False)); bia.say('Recebi na antiga',False); time.sleep(2)
print('0.9',adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk')); start(); print('HISTORICO MANTIDO',has('Recebi na antiga')); tap('Bia Nogueira'); print('ANTIGA',has('mensagem da versao antiga')); shot('1-atualizado')
tap('Mensagem'); typ('agora na nova'); tap('Enviar'); time.sleep(2); back(); print('BIA A DOIS',bia.read(False)); back()
# foto de perfil
face('/tmp/eu.jpg',(255,182,39),(236,178,140),(60,30,20)); adb('push','/tmp/eu.jpg','/sdcard/Pictures/eu.jpg'); adb('shell','content','call','--uri','content://media','--method','scan_volume','--arg','external_primary'); time.sleep(2)
tap('Você'); tap('Foto de perfil'); shot('2-origem'); tap('Galeria'); pick(); shot('3-perfil'); time.sleep(1)
r=bia.read(False); print('BIA RECEBEU FOTO',[x[0] for x in r]); 
bf=face('/tmp/b.jpg',(47,111,126),(150,90,60),(30,15,20)); cf=face('/tmp/c.jpg',(143,201,217),(200,140,100),(90,50,20))
bia.say('',False,event='profile',photo=small(bf,'/tmp/bs.jpg'),photo_at=now()); bia.say('Essa eu mandei errado',False); 
im=Image.new('RGB',(1200,800),(245,138,107)); d=ImageDraw.Draw(im); d.rectangle([0,480,1200,800],fill=(122,35,80)); d.ellipse([650,180,930,460],fill=(255,243,214)); im.save('/tmp/a.jpg')
bia.say('Olha isso',False,file=sfile(bia,open('/tmp/a.jpg','rb').read(),False,type='photo',width=1200,height=800)); time.sleep(3)
tap('Conversas'); shot('4-lista'); tap('Bia Nogueira'); time.sleep(1)
hold('Olha isso'); shot('5-opcoes-foto'); tap('Salvar na galeria'); time.sleep(2); print('NA GALERIA',adb('shell','ls','/sdcard/Pictures/Phup').decode().strip()); back()
hold('agora na nova'); shot('6-opcoes-minha'); tap('Apagar para todos'); time.sleep(2); print('PEDIDO',bia.read(False))
hold('Essa eu mandei errado'); tap('Apagar para mim'); bia.say('oi?',False,event='coisa_do_futuro'); time.sleep(1); shot('7-apagadas'); print('FUTURO IGNORADO',not has('oi?'))
back()
# grupo
tap('Nova conversa'); tap('Novo grupo'); tap('Nome do grupo'); typ('Praia'); tap('Usuário da pessoa'); typ('caio'); tap('Incluir usuário'); back(); tap('Bia Nogueira'); tap('Criar grupo'); time.sleep(4); bia.read(); caio.read()
caio.say('',event='profile',photo=small(cf,'/tmp/cs.jpg'),photo_at=now()); caio.say('Chego às dez')
tap('Praia'); tap('Foto do grupo'); tap('Galeria'); pick(); shot('8-grupo'); time.sleep(1); print('CAIO',[x[0] for x in caio.read()]); back(); shot('9-conversa-grupo'); back()
hold('Praia'); shot('10-opcoes-grupo'); back(); hold('Bia Nogueira'); tap('Apagar conversa'); shot('11-apagar'); tap('Apagar'); time.sleep(2); shot('12-lista'); print('SUMIU',not has('Bia Nogueira'))
bia.say('Voltei',False); time.sleep(2); shot('13-voltou'); adb('shell','am','force-stop','br.com.kobbo.phup'); start(); shot('14-reaberto')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E'))
