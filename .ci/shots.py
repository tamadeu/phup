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
bia=P('bia','Bia Nogueira'); caio=P('caio','Caio Duarte'); rafa=P('rafa','Rafa Lima')
adb('logcat','-c'); print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk'))
adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(6)
tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2); tap('Código'); typ(code('talles@exemplo.com')); time.sleep(3)
tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); tap('Começar a conversar'); time.sleep(3); tap('Allow')
tap('Nova conversa'); tap('Usuário da pessoa'); typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('segredo do bolo'); tap('Enviar'); time.sleep(3); print('BIA A DOIS',bia.read(False)); bia.say('Bora marcar',False); back(2)
tap('Nova conversa'); shot('1-nova'); tap('Novo grupo'); shot('2-vazio')
tap('Nome do grupo'); typ('Trilha de domingo'); tap('Usuário da pessoa'); typ('caio'); tap('Incluir usuário'); back(); tap('Bia Nogueira'); shot('3-escolha')
tap('Usuário da pessoa'); typ('ninguem'); back(); tap('Criar grupo'); time.sleep(2); shot('4-erro'); tap('@ninguem'); tap('Criar grupo'); time.sleep(4); shot('5-criado')
print('NOME NO SERVIDOR', db("select count(*) from envelopes where position('Trilha' in encode(payload,'escape'))>0"))
print('BIA',bia.read()); print('CAIO',caio.read())
tap('Mensagem'); typ('Alguem tem bastao sobrando'); tap('Enviar'); time.sleep(2); back(); print('BIA',bia.read()); print('CAIO',caio.read())
bia.say('Tenho um par, levo'); bia.say('E levo o café também'); caio.say('Saímos às 6h da praça'); time.sleep(3); shot('6-conversa')
call('POST',f"/groups/{'x'}/members",caio.t,{'usernames':['rafa']}) if False else None
tap('Ver o grupo') if False else tap('Trilha de domingo'); shot('7-grupo')
tap('Adicionar pessoas'); tap('Usuário da pessoa'); typ('rafa'); back(); shot('8-adicionar'); tap('Adicionar'); time.sleep(4); shot('9-com-rafa')
print('RAFA',rafa.read()); rafa.say('Cheguei!'); time.sleep(2); print('BIA',bia.read()); 
tap('Caio Duarte'); time.sleep(1); shot('10-pessoa'); tap('Código de segurança'); shot('11-codigo'); tap('Fechar'); tap('Remover do grupo'); tap('Remover',True); time.sleep(3); shot('12-sem-caio')
try: caio.chat(True); print('CAIO AINDA VE')
except IndexError: print('CAIO FORA True')
tap('Mudar nome'); tap('Trilha de domingo',True); adb('shell','input','keyevent','123'); typ(' na serra'); shot('13-renomear'); tap('Salvar'); time.sleep(2); back(); time.sleep(1)
rafa.say('Boa!'); time.sleep(2); shot('14-avisos'); print('BIA',bia.read()); back(); shot('15-lista')
gid=bia.chat(True)['id']; me=db("select id from users where username='talles'"); 
tap('Trilha de domingo na serra'); tap('Trilha de domingo na serra'); tap('Sair do grupo'); shot('16-sair'); tap('Sair',True); time.sleep(3); back(); time.sleep(1); shot('17-saiu')
print('ADMIN AGORA', db("select u.username from chat_members m join users u on u.id=m.user_id join chats c on c.id=m.chat_id where c.pair_key is null and m.admin"))
adb('shell','am','force-stop','br.com.kobbo.phup'); adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(5); shot('18-reaberto')
open('shots/log.txt','wb').write(adb('logcat','-d','-s','AndroidRuntime:E'))
