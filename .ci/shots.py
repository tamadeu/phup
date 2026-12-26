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

import asyncio,threading,fractions,numpy as np,av
from aiortc import RTCPeerConnection,VideoStreamTrack,RTCSessionDescription,RTCConfiguration,RTCIceServer,MediaStreamTrack
loop=asyncio.new_event_loop(); threading.Thread(target=loop.run_forever,daemon=True).start()
run=lambda c,t=30: asyncio.run_coroutine_threadsafe(c,loop).result(t)
class Tone(MediaStreamTrack):
    kind='audio'
    def __init__(s): super().__init__(); s.n=0; s.t=None
    async def recv(s):
        if s.t is None: s.t=time.time()
        w=s.t+s.n/48000-time.time()
        if w>0: await asyncio.sleep(w)
        a=(np.sin(2*np.pi*440*(np.arange(960)+s.n)/48000)*12000).astype(np.int16)
        f=av.AudioFrame.from_ndarray(a.reshape(1,-1),format='s16',layout='mono'); f.sample_rate=48000; f.pts=s.n; f.time_base=fractions.Fraction(1,48000); s.n+=960; return f
class Pattern(VideoStreamTrack):
    # Fundo que muda de cor e um quadrado que anda, em pe, como a camera de um celular.
    async def recv(s):
        pts,tb=await s.next_timestamp(); n=pts//3000; a=np.zeros((640,360,3),np.uint8); a[:]=(230,120+n%60,40); a[:40]=(20,200,90)
        y=60+(n*6)%480; a[y:y+100,130:230]=(255,255,255); f=av.VideoFrame.from_ndarray(a,format='rgb24'); f.pts=pts; f.time_base=tb; return f
only=lambda sdp: ''.join(l for l in sdp.splitlines(True) if not l.startswith('a=candidate') or 'typ relay' in l)
class Rtc:
    def __init__(c,p,video=True):
        r=call('GET','/calls/relay',p.t); c.frames=0; c.pics=0; c.size=None; c.last=None; c.states=[]; c.heard=[]; c.bytes=0; c.ch=None
        async def mk():
            c.pc=RTCPeerConnection(RTCConfiguration([RTCIceServer(r['urls'][1],r['username'],r['password'])])); c.pc.addTrack(Tone())
            if video:
                c.pc.addTrack(Pattern()); c.ch=c.pc.createDataChannel('avisos',negotiated=True,id=0)
                @c.ch.on('message')
                def msg(m): c.heard.append(m if isinstance(m,str) else m.decode())
            @c.pc.on('track')
            def tr(t):
                async def eat():
                    while True:
                        f=await t.recv()
                        if t.kind=='audio': c.frames+=1
                        else: c.pics+=1; c.size=(f.width,f.height); c.last=f
                asyncio.ensure_future(eat())
            @c.pc.on('connectionstatechange')
            def cs(): c.states.append(c.pc.connectionState)
        run(mk())
    def tell(c,on):
        async def go(): c.ch.send(json.dumps({'camera':on}))
        run(go())
    def pic(c,n): c.last and c.last.to_image().save(f'shots/{n}.png')
    def answer(c,sdp):
        async def go():
            await c.pc.setRemoteDescription(RTCSessionDescription(only(sdp),'offer')); await c.pc.setLocalDescription(await c.pc.createAnswer()); return only(c.pc.localDescription.sdp)
        return run(go())
    def offer(c):
        async def go(): await c.pc.setLocalDescription(await c.pc.createOffer()); return only(c.pc.localDescription.sdp)
        return run(go())
    def accept(c,sdp): run(c.pc.setRemoteDescription(RTCSessionDescription(only(sdp),'answer')))
    def close(c): run(c.pc.close())
def wait(p,ev,t=25):
    end=time.time()+t
    while time.time()<end:
        for x in raw(p):
            if x.get('event')==ev: return x
            print('  outro:',x.get('event'),x['text'][:40])
        time.sleep(.3)
    print('NAO CHEGOU',ev); shot('erro-'+ev)
def sig(p,ev,cid,**k): p.say('',False,event=ev,call={'id':cid,**k})
def sound():
    o=adb('shell','dumpsys','media.audio_flinger').decode(errors='replace'); best=[]; name=''
    for l in o.splitlines():
        m=re.search(r'(Output thread|Input thread).*?name (\S+)',l); name=m.group(2) if m else name
        v=[float(x) for x in re.findall(r'\s(-\d+\.\d)(?=\s|$)',l)] if re.match(r'\s*\d\d-\d\d \d\d:',l) else []
        if v and max(v)>-60: best.append((name,l.strip()[:14],max(v)))
    return best[-3:]
def grow(c): f=c.frames; time.sleep(2); return c.frames-f
def color(rgb):
    import io
    im=Image.open(io.BytesIO(adb('exec-out','screencap','-p'))).convert('RGB').crop((0,0,1080,700)); px=im.load()
    m=[(x,y) for y in range(0,700,6) for x in range(0,1080,6) if all(abs(a-b)<14 for a,b in zip(px[x,y],rgb))]
    if len(m)<100: print('SEM BOTAO',len(m)); return
    at(sum(x for x,_ in m)//len(m),sum(y for _,y in m)//len(m))
def at(x,y): adb('shell','input','tap',str(x),str(y)); time.sleep(1.2)
def mode(): return re.findall(r'mode.*COMMUNICATION|mMode.*',adb('shell','dumpsys','audio').decode(errors='replace'))[:2]
def svc(): return re.findall(r'types=0x[0-9a-f]+',adb('shell','dumpsys','activity','services','br.com.kobbo.phup').decode(errors='replace'))[:2]
def wake():
    adb('shell','cmd','deviceidle','tempwhitelist','-d','15000','br.com.kobbo.phup')
    print('WAKE',adb('shell','am','broadcast','-a','com.google.android.c2dm.intent.RECEIVE','-n','br.com.kobbo.phup/com.google.firebase.iid.FirebaseInstanceIdReceiver','--es','type','wake','--es','from','1','--es','google.message_id',str(time.time())).decode()[-80:])


def flow(c,t=4): p,f=c.pics,c.frames; time.sleep(t); return f'{(c.pics-p)/t:.1f} imagens/s {c.size} som {c.frames-f}'
def cam(): 
    o=adb('shell','dumpsys','media.camera').decode(errors='replace'); return re.findall(r'Client Package Name: \S+',o)[:1] or 'camera fechada'
def up(c,t=25):
    t0=time.time()
    while 'connected' not in c.states and time.time()-t0<t: time.sleep(.2)
    print('CONECTOU em %.1fs'%(time.time()-t0),c.states)
def ctl(label):
    for _ in range(4):
        m=[e for e in nodes() if label in (e.get('text'),e.get('content-desc'))]
        if m:
            a,b,c,d=map(int,re.findall(r'\d+',m[0].get('bounds'))); at(540,1100)
            if not any(label in (e.get('text'),e.get('content-desc')) for e in nodes()): at(540,1100)
            at((a+c)//2,(b+d)//2); return
        at(540,1100)
    print('NAO ACHEI controle',label)
def tasks(): t=adb('shell','dumpsys','activity','activities').decode(errors='replace'); return 'JANELINHA' if re.search(r'Task\{[^\n]*mode=pinned',t) else re.findall(r'topResumedActivity=.*?/(\S+)',t)
def ring(video=True,flag=None,p=bia):
    c=Rtc(p,video); i=str(uuid.uuid4()); sig(p,'call_offer',i,sdp=c.offer(),video=video if flag is None else flag); return c,i

import traceback
try:
    # 1. Video feito pelo app
    start(); tap('Bia Nogueira'); time.sleep(1); shot('01-conversa'); tap('Chamada de vídeo'); time.sleep(2); shot('02-permissao'); tap('While using the app'); time.sleep(1.5); tap('While using the app'); t0=time.time()
    o=wait(bia,'call_offer'); print('CONVITE em %.1fs'%(time.time()-t0),'video',o['call'].get('video'),'tamanho',len(o['call']['sdp'])); time.sleep(2); shot('03-chamando'); print('camera',cam())
    c=Rtc(bia); sig(bia,'call_answer',o['call']['id'],sdp=c.answer(o['call']['sdp'])); up(c); time.sleep(5); print('DO APP',flow(c),'avisos',c.heard); c.pic('04-o-que-bia-ve'); shot('05-bia-sem-camera')
    c.tell(True); time.sleep(3); shot('06-com-video'); print('som no app',sound(),svc()); time.sleep(5); shot('07-sem-botoes'); at(540,1300); time.sleep(1); shot('08-botoes-de-volta')
    ctl('Virar'); time.sleep(3); print('VIROU',flow(c)); c.pic('09-traseira'); shot('10-virou')
    ctl('Câmera'); time.sleep(2); print('SEM CAMERA',flow(c),c.heard[-1:],cam()); shot('11-sem-minha-camera'); ctl('Câmera'); time.sleep(3); print('COM CAMERA',flow(c),c.heard[-1:])
    adb('shell','input','keyevent','3'); time.sleep(3); shot('12-janelinha'); print('JANELINHA',flow(c),tasks(),cam())
    bia.say('Mensagem durante a janelinha',False); time.sleep(3); shot('13-aviso-na-janelinha')
    start(); time.sleep(1); shot('14-app-com-janelinha'); at(540,178); time.sleep(3); shot('15-de-volta'); print('DE VOLTA',flow(c),tasks())
    adb('shell','input','keyevent','223'); time.sleep(4); print('TELA APAGADA',flow(c),c.heard[-1:],cam()); adb('shell','input','keyevent','224'); time.sleep(1); adb('shell','wm','dismiss-keyguard'); time.sleep(5); print('TELA ACESA',flow(c),c.heard[-1:],cam(),tasks()); shot('16-tela-acesa'); adb('shell','input','keyevent','3'); time.sleep(3); adb('shell','cmd','statusbar','expand-notifications'); time.sleep(2); shot('16b-aviso'); tap('Bia Nogueira'); time.sleep(3); shot('16c-pelo-aviso'); print('PELO AVISO DA CHAMADA',tasks()); adb('shell','cmd','statusbar','collapse'); time.sleep(1); shot('16d')
    adb('shell','settings','put','system','accelerometer_rotation','0'); adb('shell','settings','put','system','user_rotation','1'); time.sleep(4); shot('17-deitado'); print('DEITADO',flow(c)); c.pic('18-bia-ve-deitado'); adb('shell','settings','put','system','user_rotation','0'); time.sleep(3)
    c.tell(False); time.sleep(2); shot('19-bia-desligou')
    sig(bia,'call_end',o['call']['id'],reason='hangup'); time.sleep(5); c.close(); print('fim',cam(),svc()); shot('20-historico')
    
    
except Exception: traceback.print_exc(); shot('erro-parte1')
try:
    # 2. Recebe com video; atende sem camera
    start(); c,i=ring(); time.sleep(3); shot('21-recebendo'); print('antes de atender',cam()); tap('Atender sem câmera'); a=wait(bia,'call_answer'); c.accept(a['call']['sdp']); up(c); c.tell(True); time.sleep(4); print('SEM CAMERA',flow(c),c.heard,cam()); shot('22-so-vejo'); ctl('Câmera'); time.sleep(4); print('LIGUEI',flow(c),c.heard[-1:]); shot('23-liguei')
    back(); time.sleep(3); shot('24-voltar-vira-janelinha'); print(tasks()); sig(bia,'call_end',i,reason='hangup'); time.sleep(5); c.close(); print('fim',cam(),tasks()); shot('25-fim')
    
    
except Exception: traceback.print_exc(); shot('erro-parte2')
try:
    # 3. Voz que vira video, e versao antiga
    start(); c,i=ring(flag=False); time.sleep(3); shot('26-voz-recebida'); tap('Atender'); a=wait(bia,'call_answer'); c.accept(a['call']['sdp']); up(c); time.sleep(3); print('VOZ',flow(c),c.heard,cam()); shot('27-voz'); c.tell(True); time.sleep(3); shot('28-ela-ligou-a-camera'); ctl('Câmera'); time.sleep(3); print('AS DUAS',flow(c)); shot('29-as-duas'); ctl('Encerrar'); e=wait(bia,'call_end'); print('FIM',e and e['call']); time.sleep(3); c.close()
    c,i=ring(video=False); time.sleep(3); tap('Atender'); a=wait(bia,'call_answer'); c.accept(a['call']['sdp']); up(c); time.sleep(3); print('ANTIGA',c.frames); tap('Câmera'); time.sleep(1); shot('30-versao-antiga'); ctl('Encerrar'); wait(bia,'call_end'); time.sleep(3); c.close()
    
    
except Exception: traceback.print_exc(); shot('erro-parte3')
try:
    # 4. App fechado e tela bloqueada
    adb('shell','input','keyevent','3'); time.sleep(2); c,i=ring(); wake(); time.sleep(4); shot('31-aviso-fora'); color((31,137,61)); a=wait(bia,'call_answer'); c.accept(a['call']['sdp']); up(c); c.tell(True); time.sleep(4); print('PELO AVISO',flow(c),cam()); shot('32-pelo-aviso'); ctl('Encerrar'); wait(bia,'call_end'); time.sleep(4); c.close(); print('fim',cam())
    adb('shell','locksettings','set-pin','1234'); adb('shell','input','keyevent','223'); time.sleep(8); c,i=ring(); wake(); time.sleep(5); shot('33-bloqueada'); tap('Atender'); a=wait(bia,'call_answer')
    if a: c.accept(a['call']['sdp']); up(c); c.tell(True); time.sleep(4); print('BLOQUEADA',flow(c),cam()); shot('34-bloqueada-video')
    sig(bia,'call_end',i,reason='hangup'); time.sleep(5); shot('35-volta-ao-bloqueio'); c.close(); adb('shell','input','keyevent','224'); adb('shell','input','keyevent','82'); time.sleep(1); typ('1234'); adb('shell','input','keyevent','66'); time.sleep(2); adb('shell','locksettings','clear','--old','1234')
    
    
except Exception: traceback.print_exc(); shot('erro-parte4')
try:
    # 5. Lista, escolha e foto com a camera proibida
    start(); back(); start(); tap('Chamadas'); shot('36-aba'); tap('Nova chamada'); time.sleep(1); tap('Bia Nogueira',True); time.sleep(1); shot('37-escolha'); back(2)
    adb('shell','pm','revoke','br.com.kobbo.phup','android.permission.CAMERA'); time.sleep(2); start(); tap('Conversas'); tap('Bia Nogueira'); time.sleep(1); tap('Anexar'); time.sleep(1); tap('Câmera'); time.sleep(2); shot('38-foto-pede'); tap('While using the app'); time.sleep(4); shot('39-foto-camera'); back(2); time.sleep(1); shot('40-historico')
    
except Exception: traceback.print_exc(); shot('erro-parte5')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E','libc:F','DEBUG:F'))
