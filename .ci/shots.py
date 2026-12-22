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
    for _ in range(20):
        m=re.findall(re.escape(mail)+r': (\d{6})',open('server.log').read())
        if m: return m[-1]
        time.sleep(.5)
call('POST','/auth/code',b={'email':'bia@exemplo.com'}); bia=call('POST','/auth/verify',b={'email':'bia@exemplo.com','code':code('bia@exemplo.com')})['token']
call('PUT','/me',bia,{'name':'Bia Nogueira','username':'bia'})
adb('logcat','-c'); print(adb('install','-r','android/app/build/outputs/apk/debug/app-debug.apk'))
adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(6); shot('1-email')
tap('E-mail'); typ('talles@exemplo.com'); tap('Receber código'); time.sleep(2)
tap('Código'); typ('000'); shot('2-codigo'); adb('shell','input','keyevent','67','67','67'); typ(code('talles@exemplo.com')); time.sleep(3)
tap('Nome'); typ('Talles'); tap('Usuário'); typ('talles'); shot('3-perfil'); tap('Começar a conversar'); time.sleep(3); shot('4-vazio')
tap('Nova conversa'); tap('Usuário da pessoa'); typ('ninguem'); tap('Abrir conversa',True); time.sleep(2); shot('5-nao-achou')
for _ in range(7): adb('shell','input','keyevent','67')
typ('bia'); tap('Abrir conversa',True); time.sleep(3)
tap('Mensagem'); typ('Oi Bia'); tap('Enviar'); time.sleep(2); shot('6-enviada')
c=call('GET','/chats',bia)[0]; print(json.dumps(c)); mid=c['last_message']['id']
call('POST',f"/chats/{c['id']}/receipt",bia,{'message_id':mid,'read':True})
for t in ('Oi! Funcionou','Chegou na hora'): call('POST',f"/chats/{c['id']}/messages",bia,{'client_id':str(uuid.uuid4()),'text':t})
time.sleep(2); shot('7-resposta')
adb('shell','cmd','connectivity','airplane-mode','enable'); time.sleep(3)
tap('Mensagem'); typ('Escrita sem rede'); tap('Enviar'); time.sleep(1); shot('8-sem-rede')
adb('shell','cmd','connectivity','airplane-mode','disable'); time.sleep(40); shot('9-rede-voltou')
print('ULTIMA NO SERVIDOR',call('GET','/chats',bia)[0]['last_message']['text'], 'LIDO',call('GET','/chats',bia)[0]['peer_read_id'])
adb('shell','input','keyevent','4'); time.sleep(1); adb('shell','input','keyevent','4'); time.sleep(1)
call('POST',f"/chats/{c['id']}/messages",bia,{'client_id':str(uuid.uuid4()),'text':'Te mandei uma foto'}); time.sleep(2); shot('10-lista')
adb('shell','am','force-stop','br.com.kobbo.phup'); adb('shell','am','start','-W','-n','br.com.kobbo.phup/.MainActivity'); time.sleep(4); shot('11-reaberto')
tap('Você'); shot('12-voce'); tap('Sair'); shot('13-sair'); tap('Sair',True); time.sleep(2); shot('14-saiu')
open('shots/log.txt','wb').write(adb('logcat','-d','-b','crash'))
