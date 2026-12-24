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




def lista(): return [e.get('text') for e in nodes() if e.get('text') in ('Bia Nogueira','Caio Duarte','Dora Lima','Duda Reis','Mãe','Fixadas','Não lidas','Recentes','Talles (você)')]
# Agenda do celular
adb('shell','content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:'); 
rid=re.findall(r'_id=(\d+)',adb('shell','content query --uri content://com.android.contacts/raw_contacts --projection _id').decode())[-1]
adb('shell',f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{rid} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:Bianca_Trabalho"); adb('shell',f"content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:{rid} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:11999990000")
dora=P('dora','Dora Lima'); duda=P('duda','Duda Reis')
def abrir(u_):
    tap('Nova conversa'); tap('Usuário da pessoa'); typ(u_); tap('Abrir conversa',True); time.sleep(3); tap('Mensagem'); typ('oi'); tap('Enviar'); time.sleep(2); back(2)
for x in ('caio','dora','duda'): abrir(x)
bia.say('Chegou o orçamento?',False); time.sleep(3); shot('01-lista'); print('ANTES',lista())
hold('Bia Nogueira'); shot('02-opcoes'); tap('Fixar no topo'); time.sleep(1); shot('03-fixada')
for n in ('Caio Duarte','Dora Lima'): hold(n); tap('Fixar no topo')
time.sleep(1); shot('04-tres'); hold('Duda Reis'); tap('Fixar no topo'); time.sleep(.3); shot('05-limite'); print('TRES',lista())
duda.say('Mensagem nova da Duda',False); time.sleep(3); shot('06-nova-embaixo'); print('NOVA',lista()); hold('Dora Lima'); tap('Desafixar'); print('DESAFIXOU',lista())
# Listas
tap('Nova lista'); time.sleep(1); shot('10-nova-lista'); tap('Nome da lista'); typ('Trabalho'); back(); tap('Bia Nogueira'); tap('Caio Duarte'); shot('11-escolheu'); tap('Salvar'); time.sleep(1); shot('12-salva'); tap('Trabalho'); time.sleep(1); shot('13-filtrada'); print('TRABALHO',lista())
tap('Trabalho'); time.sleep(1); shot('14-editar'); tap('Caio Duarte'); tap('Salvar'); time.sleep(1); print('SEM CAIO',lista()); tap('Tudo'); hold('Dora Lima'); tap('Listas'); shot('15-listas-da-conversa'); tap('Trabalho',True); tap('Nova lista',True); time.sleep(1); shot('16-nova-com-dora'); tap('Nome da lista'); typ('Familia'); back(); tap('Salvar'); time.sleep(1); shot('17-duas'); tap('Familia'); print('FAMILIA',lista()); tap('Trabalho'); time.sleep(1); print('TRABALHO COM DORA',lista()); bia.say('Outra',False); time.sleep(2); tap('Familia'); time.sleep(1); shot('18-contador'); tap('Grupos'); time.sleep(1); shot('19-grupos-vazio'); tap('Tudo')
# Contato do celular
tap('Bia Nogueira'); time.sleep(2); tap('Bia Nogueira'); time.sleep(2); shot('20-perfil'); tap('Vincular a um contato do celular'); time.sleep(5); shot('21-agenda'); print('AGENDA',[e.get('text') for e in nodes() if e.get('text')]); tap('Bianca_Trabalho'); time.sleep(3); shot('22-vinculado'); print('PERMISSAO',adb('shell','dumpsys package br.com.kobbo.phup | grep -c CONTACTS').decode())
tap('Ver nos contatos do celular'); time.sleep(4); shot('23-no-celular'); print('TOPO',adb('shell','dumpsys activity activities | grep -m1 topResumed').decode()); back(); time.sleep(1); back(); time.sleep(1); shot('24-conversa'); back(); time.sleep(1); shot('25-lista-com-nome')
adb('shell','input','keyevent','3'); time.sleep(3); bia.say('Aviso com o nome certo?',False); time.sleep(4); adb('shell','cmd','statusbar','expand-notifications'); time.sleep(2); shot('26-aviso'); adb('shell','cmd','statusbar','collapse')
adb('shell','am','force-stop','br.com.kobbo.phup'); start(); shot('27-reaberto'); tap('Buscar pessoas e grupos'); typ('nogueira'); time.sleep(1); shot('28-busca-pelo-nome-antigo'); back()
tap('Bianca_Trabalho'); time.sleep(2); tap('Bianca_Trabalho'); time.sleep(1); tap('Desvincular'); time.sleep(1); shot('29-desvincular'); tap('Desvincular',True); time.sleep(1); shot('30-desvinculado'); back(2)
start(); tap('Trabalho'); tap('Trabalho'); tap('Apagar lista'); time.sleep(1); shot('31-apagar'); tap('Apagar'); time.sleep(1); shot('32-fim')
# Versão da loja: só abre, contra o servidor de verdade
adb('uninstall','br.com.kobbo.phup'); print('LOJA',adb('install','release.apk')); start(); time.sleep(8); shot('90-versao-da-loja'); print('TOPO',adb('shell','dumpsys activity activities | grep -m1 topResumed').decode(),adb('logcat','-d','-b','crash').decode()[-1500:],adb('shell','logcat -d | grep -E "kobbo.phup|dlopen|linker" | tail -25').decode()[-3000:])
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E')); print('Success FIM')
