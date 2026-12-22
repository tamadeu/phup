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
            else: out.append(json.loads(s.d.decrypt(s.g[e['generation']],un(e['payload'])))['text'])
        if es: call('POST',f"/chats/{c['id']}/receipt",s.t,{'message_id':es[-1]['id'],'read':True})
        return out
    def say(s,t):
        c=s.chat(); i=str(uuid.uuid4()); g=c['generation']
        call('POST',f"/chats/{c['id']}/messages",s.t,{'client_id':i,'generation':g,'payload':b64(s.d.encrypt(s.g[g],json.dumps({'id':i,'text':t,'sent_at':int(time.time()*1000)}).encode()))})
s_=s; DB=s.run('docker ps -q --filter ancestor=postgres:17-alpine',shell=True,capture_output=True,text=True).stdout.strip()
def db(q): return s.run(['docker','exec',DB,'psql','-U','postgres','-Atc',q],capture_output=True,text=True).stdout.strip()
bia=Bia(True)
adb('logcat','-c'); print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk'))
adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(6)
tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2); shot('1-codigo')
tap('Código'); typ(code('talles@exemplo.com')); time.sleep(3)
tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); tap('Começar a conversar'); time.sleep(3)
tap('Nova conversa'); tap('Usuário da pessoa'); typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('segredo do bolo'); tap('Enviar'); time.sleep(3); shot('2-enviada')
print('NA FILA', db("select kind,generation,length(payload),position('segredo' in encode(payload,'escape')) from envelopes"))
print('BIA LEU',bia.read()); print('DEPOIS DE LER', db('select count(*) from envelopes'))
bia.say('Anotado, ninguém mais viu'); time.sleep(3); shot('3-resposta')
tap('Bia Nogueira'); time.sleep(1); shot('4-codigo-seguranca'); print('CODIGO NA BIA',bia.d.safety_number(bia.peer,bia.key)); tap('Fechar')
adb('shell','cmd','connectivity','airplane-mode','enable'); time.sleep(3)
tap('Mensagem'); typ('sem rede'); tap('Enviar'); time.sleep(1)
adb('shell','am','force-stop','br.com.kobbo.phup'); adb('shell','cmd','connectivity','airplane-mode','disable'); time.sleep(12)
adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(10); shot('5-lista-reaberto')
print('BIA LEU',bia.read())
tap('Bia Nogueira'); tap('Mensagem'); typ('antes da troca'); tap('Enviar'); time.sleep(2)
bia=Bia(False); time.sleep(1)
tap('Mensagem'); typ('depois da troca'); tap('Enviar'); time.sleep(5); print('BIA NOVA LEU',bia.read()); time.sleep(1); shot('6-troca')
adb('shell','input','keyevent','4'); time.sleep(1); adb('shell','input','keyevent','4'); time.sleep(1)
# a conta do app abre em outro lugar
db('delete from login_requests'); call('POST','/auth/code',b={'email':'talles@exemplo.com'}); time.sleep(1)
call('POST','/auth/verify',b={'email':'talles@exemplo.com','code':code('talles@exemplo.com')}); time.sleep(6); shot('7-outro-aparelho')
db('delete from login_requests'); tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2); tap('Código'); typ(code('talles@exemplo.com')); time.sleep(6); shot('8-historico-mantido')
tap('Bia Nogueira'); tap('Mensagem'); typ('voltei'); tap('Enviar'); time.sleep(5); print('BIA LEU',bia.read()); shot('9-voltei')
adb('shell','input','keyevent','4'); time.sleep(1); adb('shell','input','keyevent','4'); time.sleep(1)
tap('Você'); tap('Sair'); shot('10-sair'); tap('Sair e apagar'); time.sleep(2)
print('ARQUIVOS',adb('shell','run-as','br.com.kobbo.phup','ls','databases'))
print('TABELAS COM TEXTO', s.run(f'docker exec {DB} pg_dump -U postgres postgres | grep -c "segredo do bolo"',shell=True,capture_output=True,text=True).stdout)
open('shots/log.txt','wb').write(adb('logcat','-d','-b','crash'))
