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

def moment(p,im,cap,mins=0):
    import io; b=io.BytesIO(); im.save(b,'JPEG'); k=os.urandom(32); i=str(uuid.uuid4()); n=os.urandom(12)
    u.urlopen(u.Request(API+f"/moments/{i}",method='PUT',data=n+AESGCM(k).encrypt(n,b.getvalue(),i.encode()),headers={'authorization':'Bearer '+p.t,'content-type':'application/octet-stream'})).read()
    p.read(False); c=p.chat(False); g=c['generation']; m=str(uuid.uuid4()); at=now()-mins*60000
    call('POST',f"/chats/{c['id']}/messages",p.t,{'client_id':m,'generation':g,'silent':True,'payload':b64(p.d.encrypt(p.g[(c['id'],g)],json.dumps({'id':m,'text':cap,'sent_at':at,'event':'moment','target':i,'moment':{'type':'photo','id':i,'key':b64(k),'width':im.width,'height':im.height}}).encode()))}); return i
def praia(c,d):
    im=Image.new('RGB',(900,1400),c); q=ImageDraw.Draw(im); q.rectangle([0,900,900,1400],fill=d); q.ellipse([480,300,760,580],fill=(255,243,214)); return im

def raw(p):
    c=p.chat(False); out=[]
    for e in call('GET',f"/chats/{c['id']}/messages?after={p.after.get(c['id'],0)}",p.t):
        k=(c['id'],e['generation'])
        if e['kind']=='welcome': p.g[k]=p.d.join_group(un(e['payload']),e['sender_id'],True).id
        else: out.append(json.loads(p.d.decrypt(p.g[k],un(e['payload'])).plaintext))
        p.after[c['id']]=e['id']; call('POST',f"/chats/{c['id']}/receipt",p.t,{'message_id':e['id'],'read':True})
    return out
start(); tap('Bia Nogueira'); time.sleep(1); tap('Mensagem'); typ('Que horas a gente sai'); tap('Enviar'); time.sleep(2); back()
m=raw(bia)[-1]; bia.say('Às seis da manhã, na praça',False,reply={'id':m['id'],'author':'','text':'Que horas a gente sai'}); bia.say('',False,event='reaction',target=m['id']) if False else None
i=str(uuid.uuid4()); bia.say('❤️',False,event='reaction',target=m['id']); time.sleep(3); shot('1-citada-e-reacao'); print('REACAO',has('❤️'))
hold('Às seis da manhã, na praça'); shot('2-opcoes'); tap('👍'); time.sleep(2); hold('Às seis da manhã, na praça'); tap('Mais emojis'); shot('3-emojis'); tap('🎉'); time.sleep(2); print('BIA VIU',[(x.get('event'),x['text']) for x in raw(bia)])
n=[e for e in nodes() if e.get('text')=='Às seis da manhã, na praça'][0]; a,b,c,d=map(int,re.findall(r'\d+',n.get('bounds'))); adb('shell','input','swipe',str(a+60),str((b+d)//2),str(a+460),str((b+d)//2),'350'); time.sleep(1); shot('4-respondendo'); print('ARRASTOU',has('Respondendo a Bia Nogueira'))
tap('Mensagem'); typ('Combinado'); shot('5-digitando'); e=[x for x in nodes() if x.get('content-desc')=='Enviar'][0]; q=list(map(int,re.findall(r'\d+',e.get('bounds')))); adb('shell','input','tap',str((q[0]+q[2])//2),str((q[1]+q[3])//2)); open('shots/5b-logo-apos.png','wb').write(adb('exec-out','screencap','-p')); time.sleep(2); back(); x=raw(bia)[-1]; print('CITOU',x['text'],x['reply']['text']); shot('6-respondida')
tap('Mensagem'); typ('Feliz aniversario'); tap('Agendar'); time.sleep(1); back() if has('Respondendo') else None; shot('7-quando'); tap('Escolher data e hora'); shot('8-data'); tap('Continuar'); shot('9-hora'); tap('Voltar'); tap('Cancelar')
adb('shell','appops','set','br.com.kobbo.phup','SCHEDULE_EXACT_ALARM','allow'); tap('Agendar'); time.sleep(1); shot('10-liberado'); tap('Daqui a 1 hora'); time.sleep(1); back() if has('q') else None; shot('11-agendada'); print('NAO SAIU',raw(bia)==[])
[tap(e.get('text')) for e in nodes() if (e.get('text') or '').startswith('Agendada')][:1]; time.sleep(1); shot('12-lista-agendadas'); back()
adb('shell','input','keyevent','3'); time.sleep(3); adb('shell','am','kill','br.com.kobbo.phup'); time.sleep(3); print('PROCESSO',adb('shell','pidof','br.com.kobbo.phup')); print('ALARME',b'br.com.kobbo.phup' in adb('shell','dumpsys','alarm'))
print(adb('root')); time.sleep(4); adb('wait-for-device'); now_=int(adb('shell','date','+%s').strip()); adb('shell','settings','put','global','auto_time','0'); print('RELOGIO',adb('shell','date','@'+str(now_+3605))); time.sleep(25)
print('PROCESSO DEPOIS',adb('shell','pidof','br.com.kobbo.phup')); print('SAIU SOZINHA',[x['text'] for x in raw(bia)]); start(); shot('13-enviada')
moment(bia,praia((245,138,107),(122,35,80)),'Olha esse mar',12); time.sleep(3); tap('Momentos'); time.sleep(1); tap('Bia'); time.sleep(.5); adb('shell','input','tap','400','2160'); time.sleep(2); shot('14-responder-momento'); typ('Que lindo'); shot('15-texto'); tap('Enviar resposta'); time.sleep(3); print('MOMENTO',[(x.get('event'),x['text'],(x.get('reply') or {}).get('text')) for x in raw(bia)])
start(); time.sleep(8); tap('Conversas'); tap('Bia Nogueira'); time.sleep(1); shot('16-na-conversa')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E'))
