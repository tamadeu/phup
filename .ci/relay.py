import hashlib,hmac,json,os,socket,struct,sys
r=json.loads(sys.argv[1]);H=sys.argv[2];C=0x2112A442
U=r["username"].encode();W=r["password"].encode()
def at(t,v): return struct.pack("!HH",t,len(v))+v+b"\0"*(-len(v)%4)
def xor(ip,p): return struct.pack("!BBH",0,1,p^(C>>16))+bytes(a^b for a,b in zip(socket.inet_aton(ip),struct.pack("!I",C)))
def parse(d):
    i=20;o={}
    while i+4<=len(d):
        t,l=struct.unpack("!HH",d[i:i+4]);o[t]=d[i+4:i+4+l];i+=4+(l+3)//4*4
    return struct.unpack("!H",d[:2])[0],o
class T:
    def __init__(s,w=W): s.s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);s.s.settimeout(4);s.s.connect((H,3478));s.n=None;s.w=w
    def req(s,t,b):
        for _ in range(3):
            body=b
            if s.n:
                body+=at(6,U)+at(0x14,s.r)+at(0x15,s.n)
                h=struct.pack("!HHI",t,len(body)+24,C)+(tid:=os.urandom(12))
                k=hashlib.md5(U+b":"+s.r+b":"+s.w).digest()
                m=h+body+at(8,hmac.new(k,h+body,hashlib.sha1).digest())
            else: m=struct.pack("!HHI",t,len(body),C)+os.urandom(12)+body
            s.s.send(m);ty,a=parse(s.s.recv(2048))
            e=a.get(9);e=e and e[2]*100+e[3]
            if e in(401,438) and (not s.n or e==438): s.r=a[0x14];s.n=a[0x15];continue
            return ty,e,a
    def alloc(s):
        ty,e,a=s.req(3,at(0x19,bytes([17,0,0,0])))
        if e: return e
        x=a[0x16];s.port=struct.unpack("!H",x[2:4])[0]^(C>>16);s.ip=socket.inet_ntoa(bytes(p^q for p,q in zip(x[4:8],struct.pack("!I",C))));return "ok"
    def allow(s,ip): ty,e,a=s.req(8,at(0x12,xor(ip,0)));return e or "ok"
    def send(s,ip,p,d): b=at(0x12,xor(ip,p))+at(0x13,d);s.s.send(struct.pack("!HHI",0x16,len(b),C)+os.urandom(12)+b)
print("senha errada:",T(b"x").alloc())
a,b=T(),T();print("reserva:",a.alloc(),b.alloc(),"portas na faixa:",all(49160<=t.port<=49260 for t in(a,b)))
print("permissoes:",a.allow(b.ip),b.allow(a.ip))
a.send(b.ip,b.port,b"oi");ty,x=parse(b.s.recv(2048));print("a->b:",x.get(0x13))
b.send(a.ip,a.port,b"ola");ty,x=parse(a.s.recv(2048));print("b->a:",x.get(0x13))
for ip in("127.0.0.1","172.17.0.1","10.0.0.1"): print("rede interna",ip,a.allow(ip))
