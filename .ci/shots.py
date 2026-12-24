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
def typ(t):
    for i in range(0,len(t),3): adb('shell','input','text',t[i:i+3].replace(' ','%s')); time.sleep(.25)
    time.sleep(.8)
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
def hold(label,last=False):
    for _ in range(8):
        m=[e for e in nodes() if label in (e.get('text'),e.get('content-desc'))]
        if m:
            a,b,c,d=map(int,re.findall(r'\d+',m[-1 if last else 0].get('bounds'))); x,y=str((a+c)//2),str((b+d)//2); adb('shell','input','swipe',x,y,x,y,'900'); time.sleep(1.5); return
        time.sleep(1)
    print('NAO ACHEI (segurar)',label); shot('erro-'+label.replace(' ','_'))
def has(t): return any(t in (e.get('text') or '') or t in (e.get('content-desc') or '') for e in nodes())
def pick():
    time.sleep(3)
    for _ in range(8):
        m=[e for e in nodes() if re.match(r'(Photo taken|Media item|Photo|GIF|Animated|Video)',e.get('content-desc') or '')]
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
    db('delete from login_requests'); time.sleep(5); tap('E-mail'); time.sleep(3); typ('talles@exemplo.com'); back(); shot('01-entrar'); tap('Tenho 13 anos ou mais e aceito os termos de uso e a política de privacidade'); tap('Receber código'); time.sleep(2); tap('Código'); typ(code('talles@exemplo.com')); time.sleep(4)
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
    for j in range(a.get('parts',1)):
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

# Klipy de mentira, com imagens de verdade
import threading,http.server
K='https://static.klipy.com/ii/'; ims=[K+'935d7ab9d8c6202580a668421940ec81/14/af/eUbp2uNc.webp',K+'ffd4ac143e6335ac68951b787d3c1902/e8/3a/ymgvNqpC.webp',K+'935d7ab9d8c6202580a668421940ec81/14/af/um0L4dFH.gif']; pedidos=[]
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(h):
        pedidos.append(h.path); f=lambda x:{('gif' if x.endswith('gif') else 'webp'):{'url':x,'width':498,'height':400}}
        b=json.dumps({'result':True,'data':{'data':[{'file':{'md':f(x),'sm':f(x)}} for x in ims],'has_next':False}}).encode(); h.send_response(200); h.send_header('content-type','application/json'); h.end_headers(); h.wfile.write(b)
    def log_message(*a): pass
threading.Thread(target=http.server.HTTPServer(('0.0.0.0',9000),H).serve_forever,daemon=True).start()
for x in ims:
    try: r=u.urlopen(u.Request(x,headers={'user-agent':'okhttp/4'})); d=r.read(); print('KLIPY',r.status,len(d),d[:12])
    except Exception as e: print('KLIPY',e)
from io import BytesIO
def gifbytes():
    fs=[]
    for a in range(12):
        im=Image.new('RGB',(320,240),(255,194,74)); d=ImageDraw.Draw(im); d.ellipse([20+a*18,90,80+a*18,150],fill=(200,67,28)); fs.append(im)
    b=BytesIO(); fs[0].save(b,'GIF',save_all=True,append_images=fs[1:],duration=90,loop=0); return b.getvalue()
def attach2(p,data,t,w,h):
    k=os.urandom(32); i=str(uuid.uuid4()); c=p.chat(False)['id']; x=os.urandom(12)
    u.urlopen(u.Request(API+f"/chats/{c}/files/{i}",method='PUT',data=x+AESGCM(k).encrypt(x,data,i.encode()),headers={'authorization':'Bearer '+p.t,'content-type':'application/octet-stream'})).read()
    p.say(t+'\nAtualize',False,attachment=dict(type=t,id=i,key=b64(k),width=w,height=h,size=len(data),parts=1))
g=gifbytes(); open('/tmp/bola.gif','wb').write(g); face('/tmp/rosto.jpg',(255,194,74),(240,190,150),(60,30,20)); adb('push','/tmp/bola.gif','/sdcard/Pictures/bola.gif'); adb('push','/tmp/rosto.jpg','/sdcard/Pictures/rosto.jpg')
for f in ('bola.gif','rosto.jpg'): adb('shell','am','broadcast','-a','android.intent.action.MEDIA_SCANNER_SCAN_FILE','-d','file:///sdcard/Pictures/'+f)
inchat(); attach2(bia,open('android/app/src/main/assets/stickers/01-oi.webp','rb').read(),'sticker',512,512); attach2(bia,g,'gif',320,240)
bia.say('😂',False); bia.say('Oi 😂 gente',False); time.sleep(4); shot('01-recebidos'); shot('02-gif-se-mexe')
tap('Emojis, stickers e GIFs'); time.sleep(3); shot('03-painel-emojis'); tap('😍'); tap('❤️',True) if False else tap('😘'); shot('04-digitou'); tap('Apagar letra'); shot('05-apagou'); tap('Buscar emoji'); typ('bolo'); time.sleep(1); shot('06-busca-emoji'); tap('🎂'); shot('07-escolheu'); tap('Limpar busca'); back(); time.sleep(1); shot('08-sem-teclado'); tap('Enviar'); time.sleep(2); shot('09-enviou'); print('BIA',[x['text'] for x in raw(bia)])
if not has('Stickers'): tap('Emojis, stickers e GIFs')
tap('Pessoas'); time.sleep(1); shot('10-pessoas'); hold('👋',True); shot('11-cores-de-pele'); tap('👋🏽'); shot('12-pele'); tap('Enviar'); time.sleep(1)
tap('Stickers'); time.sleep(2); shot('13-stickers'); tap('Sticker te amo') if has('Sticker te amo') else tap('Sticker obrigado'); time.sleep(3); shot('14-enviou-sticker')
m=raw(bia); a=[x['attachment'] for x in m if x.get('attachment')]; print('STICKER',a and {k:v for k,v in a[-1].items() if k!='key'},a and fetch(bia,a[-1])[8:12])
tap('Criar'); pick(); time.sleep(3); shot('15-recorte'); tap('Quadrado'); shot('16-quadrado'); tap('Círculo'); tap('Guardar'); time.sleep(2); shot('17-criado'); tap('Meu sticker'); time.sleep(3); shot('18-enviou-o-meu')
tap('GIFs'); time.sleep(6); shot('19-gifs'); print('PEDIDOS',pedidos); tap('Search KLIPY'); typ('gato'); time.sleep(4); shot('20-busca-gif'); print('PEDIDOS',pedidos[1:]); back(); time.sleep(1); ns=[e for e in nodes() if e.get('content-desc')=='GIF' ]; print('GIFS NA TELA',len(ns)); tap('GIF',True); time.sleep(5); shot('21-enviou-gif'); print('GIF REMOTO',[x.get('gif') for x in raw(bia) if x.get('gif')])
tap('GIF da galeria'); time.sleep(3); shot('22-seletor'); print('SELETOR',[e.get('content-desc') for e in nodes() if e.get('content-desc')]); pick(); time.sleep(5); shot('23-gif-da-galeria'); a=[x['attachment'] for x in raw(bia) if x.get('attachment')]; print('GIF ARQUIVO',a and a[-1]['type'],a and fetch(bia,a[-1])==g)
back(); time.sleep(1); shot('24-painel-fechado'); tap('Mensagem'); time.sleep(2); shot('25-teclado'); tap('Emojis, stickers e GIFs'); time.sleep(2); shot('26-troca'); tap('Voltar ao teclado'); time.sleep(2); shot('27-volta'); typ('com teclado'); tap('Enviar'); time.sleep(1); shot('28-texto'); print('BIA',[x['text'] for x in raw(bia)][-1:]); back()
attach2(bia,open('android/app/src/main/assets/stickers/11-affe.webp','rb').read(),'sticker',512,512); time.sleep(3); hold('Sticker',True); shot('29-opcoes'); tap('Guardar nos meus stickers'); time.sleep(1); tap('Emojis, stickers e GIFs'); tap('Stickers'); time.sleep(2); shot('30-guardado'); back(); hold('Oi 😂 gente') if has('Oi 😂 gente') else hold('com teclado'); tap('Mais emojis'); time.sleep(2); shot('31-reagir'); back(); back(); shot('32-lista')
# Versão da loja: só abre, contra o servidor de verdade
adb('uninstall','br.com.kobbo.phup'); print('LOJA',adb('install','release.apk')); start(); time.sleep(8); shot('90-versao-da-loja'); print('TOPO',adb('shell','dumpsys activity activities | grep -m1 topResumed').decode(),adb('logcat','-d','-b','crash').decode()[-1500:],adb('shell','logcat -d | grep -E "kobbo.phup|dlopen|linker" | tail -25').decode()[-3000:])
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E')); print('Success FIM')
