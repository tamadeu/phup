import os,socket,struct,sys
H="144.91.77.113"; C=0x2112A442
def attrs(d):
    i=20;o={}
    while i+4<=len(d):
        t,l=struct.unpack("!HH",d[i:i+4]);o[t]=d[i+4:i+4+l];i+=4+(l+3)//4*4
    return o
def msg(t,body=b""): return struct.pack("!HHI",t,len(body),C)+os.urandom(12)+body
def udp(p,data,n=3):
    s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);s.settimeout(3);s.connect((H,p))
    for _ in range(n):
        try: s.send(data);return s.recv(2048)
        except ConnectionRefusedError: return "recusada (chega no servidor, ninguem ouvindo)"
        except TimeoutError: pass
    return None
def tcp(p,data=None):
    try:
        s=socket.create_connection((H,p),5)
        if not data: return "aberta"
        s.send(data);return s.recv(2048)
    except Exception as e: return repr(e)
def show(n,r):
    if isinstance(r,bytes):
        a=attrs(r);e=a.get(9)
        print(n,"tipo",hex(struct.unpack("!H",r[:2])[0]),"erro",(e[2]*100+e[3],e[4:]) if e else None,"realm",a.get(0x14),"nonce",0x15 in a,"software",a.get(0x8022))
        x=a.get(0x20)
        if x: print("   endereco visto ok, porta",struct.unpack("!H",x[2:4])[0]^(C>>16))
    else: print(n,r)
alloc=msg(3,struct.pack("!HHI",0x19,4,17<<24))
show("STUN udp",udp(3478,msg(1)))
show("TURN sem senha udp",udp(3478,alloc))
show("STUN tcp",tcp(3478,msg(1)))
show("TURN sem senha tcp",tcp(3478,alloc))
for p in (49160,49200,49260,49300): show(f"retransmissao udp {p}",udp(p,b"x",2))
show("tcp 49200",tcp(49200))
print("--- controle")
for p in (80,443,3000,22,3478,3479,49200): print("tcp",p,tcp(p))
H="stun.l.google.com"; show("STUN do Google udp 19302",udp(19302,msg(1)))
H="stun.cloudflare.com"; show("STUN da Cloudflare udp 3478",udp(3478,msg(1)))
