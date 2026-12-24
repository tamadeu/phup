# Desenha os stickers que vêm no app. Precisa do Chrome e do Pillow; rode em android/ e copie out/*.webp para app/src/main/assets/stickers.
import math,subprocess,os,base64
from PIL import Image
F=lambda n: base64.b64encode(open(f'app/src/main/res/font/{n}','rb').read()).decode()
font=[f for f in os.listdir('app/src/main/res/font') if 'gabarito' in f][-1]
INK='#10233f'
def body(c='#7cc0f8',d='#5aa6ec',sq=1,dy=0,tilt=0):
    return f'''<g transform="translate(256 {268+dy}) rotate({tilt}) scale({2-sq} {sq})">
<path d="M-62 118 q-6 34 -34 34 h40 q18 0 18 -28z M62 118 q6 34 34 34 h-40 q-18 0 -18 -28z" fill="{d}"/>
<path d="M0 -140 C34 -140 52 -118 66 -92 C96 -86 138 -42 138 26 C138 96 86 134 0 134 C-86 134 -138 96 -138 26 C-138 -42 -96 -86 -66 -92 C-52 -118 -34 -140 0 -140Z" fill="{c}"/>
<path d="M-90 -40 C-74 -72 -50 -84 -30 -86" stroke="#fff" stroke-width="13" stroke-linecap="round" fill="none" opacity=".55"/>
<ellipse cx="0" cy="78" rx="72" ry="44" fill="#fff" opacity=".28"/>
<ellipse cx="-84" cy="26" rx="21" ry="14" fill="#ff8f86" opacity=".75"/><ellipse cx="84" cy="26" rx="21" ry="14" fill="#ff8f86" opacity=".75"/>'''
END='</g>'
S=f'stroke="{INK}" stroke-width="9" stroke-linecap="round" stroke-linejoin="round" fill="none"'
def eye(x,y=-8,r=17,px=0,py=0): return f'<circle cx="{x}" cy="{y}" r="{r}" fill="{INK}"/><circle cx="{x+6+px}" cy="{y-6+py}" r="{r*.36}" fill="#fff"/>'
EYES={'on':eye(-44)+eye(44),'big':eye(-46,-10,25)+eye(46,-10,25),
'happy':f'<path d="M-64 -2 q20 -26 40 0 M24 -2 q20 -26 40 0" {S}/>','closed':f'<path d="M-64 -10 q20 20 40 0 M24 -10 q20 20 40 0" {S}/>',
'laugh':f'<path d="M-66 -24 l30 15 l-30 15 M66 -24 l-30 15 l30 15" {S}/>',
'heart':''.join(f'<path transform="translate({x} -8) scale(1.25)" d="M0 22 C-34 0 -22 -24 -6 -18 Q0 -15 0 -9 Q0 -15 6 -18 C22 -24 34 0 0 22z" fill="#e8334f"/>' for x in(-46,46)),
'up':eye(-44,-14,17,4,-3)+eye(44,-14,17,4,-3)+f'<path d="M-66 -52 q20 -12 40 -2 M30 -44 q20 -14 38 0" {S}/>',
'sad':eye(-44,-2)+eye(44,-2)+f'<path d="M-70 -34 l34 -14 M70 -34 l-34 -14" {S}/>','mad':eye(-42,2)+eye(42,2)+f'<path d="M-72 -40 l42 18 M72 -40 l-42 18" {S}/>',
'wide':''.join(f'<circle cx="{x}" cy="-12" r="29" fill="#fff" stroke="{INK}" stroke-width="7"/><circle cx="{x}" cy="-12" r="9" fill="{INK}"/>' for x in(-46,46))}
M={'smile':f'<path d="M-22 28 q22 24 44 0" {S}/>','open':f'<path d="M-32 24 h64 q-2 46 -32 46 t-32 -46z" fill="{INK}"/><path d="M-19 56 q19 -20 38 0 q-6 13 -19 13 t-19 -13z" fill="#ff6f6f"/>',
'big':f'<path d="M-46 20 h92 q-4 66 -46 66 t-46 -66z" fill="{INK}"/><path d="M-28 66 q28 -26 56 0 q-10 19 -28 19 t-28 -19z" fill="#ff6f6f"/><path d="M-41 21 h82 l-3 13 h-76z" fill="#fff"/>',
'o':f'<ellipse cx="0" cy="44" rx="16" ry="21" fill="{INK}"/>','flat':f'<path d="M-18 38 q14 -10 36 0" {S}/>','sad':f'<path d="M-24 50 q24 -26 48 0" {S}/>','wob':f'<path d="M-32 46 q10 -16 21 0 t21 0 t21 0" {S}/>','kiss':f'<path d="M-12 30 q22 2 6 12 q18 6 -4 14" {S}/>'}
A='stroke="#5aa6ec" stroke-width="34" stroke-linecap="round" fill="none"'
def arm(d,c='#5aa6ec'): return f'<path d="{d}" stroke="{c}" stroke-width="34" stroke-linecap="round" stroke-linejoin="round" fill="none"/>'
L,R='M-122 48 q-26 16 -30 46','M122 48 q26 16 30 46'
heart=lambda x,y,s,c='#e8334f': f'<path transform="translate({x} {y}) scale({s})" d="M0 22 C-34 0 -22 -24 -6 -18 Q0 -15 0 -9 Q0 -15 6 -18 C22 -24 34 0 0 22z" fill="{c}"/>'
star=lambda x,y,r,c='#ffc24a': '<path fill="%s" d="M%s z"/>'%(c,' L'.join(f'{x+math.sin(i*math.pi/5)*(r if i%2==0 else r*.45):.1f} {y-math.cos(i*math.pi/5)*(r if i%2==0 else r*.45):.1f}' for i in range(10)))
drop=lambda x,y,s=1: f'<path transform="translate({x} {y}) scale({s})" d="M0 -20 q18 24 18 36 a18 18 0 0 1 -36 0 q0 -12 18 -36z" fill="#3b8fe6"/>'
def text(t,y=486,size=84,c='#1550c8',rot=-3): return f'<text x="256" y="{y}" transform="rotate({rot} 256 {y})" text-anchor="middle" font-family="G" font-weight="800" font-size="{size}" fill="{c}" textLength="" >{t}</text>'.replace('textLength="" ','')
K={}
K['01-oi']=(body(tilt=-4)+EYES['happy']+M['open']+arm(L)+arm('M122 30 q34 -26 40 -84')+END+f'<path d="M452 150 q18 14 20 38 M430 112 q46 14 58 58" stroke="#ffc24a" stroke-width="10" stroke-linecap="round" fill="none"/>',text('Oi!',size=104))
K['02-kkk']=(body(tilt=7,dy=6)+EYES['laugh']+M['big']+arm('M-122 48 q-20 40 30 44')+arm('M122 48 q20 40 -30 44')+END+drop(92,246,1.2)+drop(424,286,1.2),text('Kkkkkk',c='#c8431c'))
K['03-te-amo']=(body()+EYES['heart']+M['open']+arm(L)+arm(R)+END+heart(74,150,1.7)+heart(438,120,2.1)+heart(462,226,1.1,'#ff8f86')+heart(108,82,1.0,'#ff8f86'),text('Te amo',c='#d11f45'))
K['04-obrigado']=(body(tilt=3)+EYES['closed']+M['smile']+arm('M-126 50 Q-70 116 -8 88')+arm('M126 50 Q70 116 8 88')+f'<path d="M-14 104 V62 q14 -14 28 0 V104z" fill="#5aa6ec"/><path d="M0 60 v42" stroke="#3d86cc" stroke-width="5" stroke-linecap="round"/>'+END+star(88,120,24)+star(432,140,18)+star(446,92,11),text('Obrigado!',size=76))
sun=''.join(f'<path d="M412 104 m0 -64 v-24" transform="rotate({a} 412 104)" stroke="#ffc24a" stroke-width="13" stroke-linecap="round"/>' for a in range(0,360,45))
K['05-bom-dia']=(sun+'<circle cx="412" cy="104" r="46" fill="#ffc24a"/>'+body(tilt=-5,dy=4)+EYES['happy']+M['open']+arm('M-118 26 q-44 -26 -40 -78')+arm('M118 26 q44 -20 44 -70')+END,text('Bom dia!',size=80,c='#c8431c'))
K['06-boa-noite']=('<path d="M92 60 a50 50 0 1 0 56 76 a42 42 0 0 1 -56 -76z" fill="#ffc24a"/>'+star(196,58,14)+body(sq=.95,dy=10)+EYES['closed']+f'<ellipse cx="0" cy="40" rx="11" ry="13" fill="{INK}"/>'+arm(L)+arm(R)+'<path d="M-82 -84 Q-30 -190 78 -178 Q118 -170 128 -116 Q92 -140 84 -84z" fill="#1550c8"/><path d="M-92 -78 Q0 -112 92 -78" stroke="#fff" stroke-width="26" stroke-linecap="round" fill="none"/><circle cx="130" cy="-104" r="19" fill="#fff"/>'+END+f'<g font-family="G" font-weight="800" fill="#1550c8"><text x="398" y="170" font-size="42">z</text><text x="428" y="132" font-size="56">z</text><text x="462" y="86" font-size="70">z</text></g>',text('Boa noite',size=80))
conf=''.join(f'<rect x="{x}" y="{y}" width="20" height="11" rx="3" transform="rotate({r} {x} {y})" fill="{c}"/>' for x,y,r,c in[(70,120,30,'#e8334f'),(110,62,-40,'#ffc24a'),(420,80,20,'#1550c8'),(456,150,60,'#e8334f'),(56,210,80,'#35b27a'),(466,236,-20,'#ffc24a'),(376,44,-60,'#35b27a'),(158,40,15,'#1550c8')])
K['07-parabens']=(conf+body(dy=12)+EYES['happy']+M['big']+arm('M-120 30 q-40 -26 -38 -70')+arm('M120 30 q40 -26 38 -70')+'<path d="M-52 -116 L6 -232 L58 -114 Q2 -138 -52 -116z" fill="#e8334f"/><path d="M-30 -158 q38 -16 68 2 M-14 -192 q22 -8 40 0" stroke="#fff" stroke-width="10" fill="none"/><circle cx="6" cy="-234" r="17" fill="#ffc24a"/>'+END,text('Parabéns!',size=78,c='#d11f45'))
K['08-beleza']=(body(tilt=-3)+EYES['on']+M['open']+arm(L)+arm('M120 52 q30 10 46 -14')+'<rect x="138" y="-24" width="56" height="58" rx="22" fill="#5aa6ec"/><path d="M152 -14 v-40" stroke="#5aa6ec" stroke-width="26" stroke-linecap="round"/><path d="M176 -4 h14 M176 14 h14" stroke="#3d86cc" stroke-width="5" stroke-linecap="round"/>'+END,text('Beleza!',size=86))
K['09-hmm']=(body(tilt=4)+EYES['up']+M['flat']+arm(L)+arm('M124 62 Q104 118 26 76')+END+'<circle cx="398" cy="140" r="11" fill="#9fc9f4"/><circle cx="424" cy="108" r="17" fill="#9fc9f4"/><circle cx="458" cy="64" r="27" fill="#9fc9f4"/>',text('Hmm...',size=88))
K['10-poxa']=(body(sq=.94,dy=12,c='#8fbfe8',d='#6fa3d2')+EYES['sad']+M['wob']+arm(L,'#6fa3d2')+arm(R,'#6fa3d2')+drop(-52,30,1)+drop(56,44,1.2)+END,text('Poxa...',size=86))
K['11-affe']=(body(c='#ff8a70',d='#ec6a50')+EYES['mad']+M['sad']+arm('M-122 40 q-46 14 -24 54','#ec6a50')+arm('M122 40 q46 14 24 54','#ec6a50')+END+'<path d="M108 118 q-34 -6 -24 -34 q-34 -18 -4 -44 M404 118 q34 -6 24 -34 q34 -18 4 -44" stroke="#c3ccd8" stroke-width="16" stroke-linecap="round" fill="none"/>',text('Affe!',size=96,c='#c8331c'))
K['12-cafezinho']=(body(tilt=-2)+EYES['happy']+M['smile']+arm(L)+arm('M122 62 Q112 108 70 94')+'<path d="M-4 50 h84 v38 q0 38 -42 38 t-42 -38z" fill="#fff" stroke="#c9d6e6" stroke-width="5"/><path d="M80 62 q32 0 28 22 q-4 18 -32 16" stroke="#fff" stroke-width="12" fill="none"/><ellipse cx="38" cy="52" rx="38" ry="9" fill="#6b3f22"/><path d="M22 34 q-10 -14 2 -26 M52 34 q-10 -14 2 -26" stroke="#c3ccd8" stroke-width="8" stroke-linecap="round" fill="none"/>'+END,text('Cafezinho?',size=70,c='#7a4a26'))
K['13-que']=(body(dy=-2)+EYES['wide']+M['o']+arm('M-120 34 q-44 -8 -50 -56')+arm('M120 34 q44 -8 50 -56')+END+'<path d="M256 88 v-52 M184 98 l-28 -44 M328 98 l28 -44" stroke="#ffc24a" stroke-width="13" stroke-linecap="round"/>',text('Quê?!',size=98,c='#c8431c'))
K['14-abraco']=(body(tilt=-6)+EYES['closed']+M['open']+arm('M-118 40 q-62 -2 -74 -42')+arm('M118 40 q62 -2 74 -42')+END+heart(70,116,1,'#ff8f86')+heart(446,132,1.3,'#ff8f86'),text('Abraço!',size=86,c='#d11f45'))
K['15-to-indo']=('<path d="M30 210 h72 M14 268 h72 M38 326 h64" stroke="#9fc9f4" stroke-width="14" stroke-linecap="round"/>'+body(tilt=13)+EYES['on']+M['open']+arm('M-118 50 q-44 -2 -40 -46')+arm('M118 40 q48 12 54 -26')+END,text('Tô indo!',size=84))
K['16-saudade']=(body(dy=4)+eye(-44,-10,22)+eye(44,-10,22)+f'<path d="M-68 -44 l30 -10 M68 -44 l-30 -10" {S}/>'+M['smile']+arm('M-122 56 Q-60 126 -14 92')+arm('M122 56 Q60 126 14 92')+heart(0,92,2)+END,text('Saudade',size=84))
html=lambda art,t:f'''<style>@font-face{{font-family:G;src:url(data:font/ttf;base64,{F(font)});font-weight:400 900}}*{{margin:0}}</style><svg width="512" height="512" viewBox="0 0 512 512" xmlns="http://www.w3.org/2000/svg"><defs><filter id="o" x="-10%" y="-10%" width="120%" height="120%"><feMorphology in="SourceAlpha" operator="dilate" radius="4" result="a"/><feGaussianBlur in="a" stdDeviation="4.5"/><feComponentTransfer result="b"><feFuncA type="linear" slope="14" intercept="-1.6"/></feComponentTransfer><feFlood flood-color="#fff"/><feComposite in2="b" operator="in" result="w"/><feDropShadow in="w" dx="0" dy="3" stdDeviation="3" flood-color="#10233f" flood-opacity=".22" result="s"/><feMerge><feMergeNode in="s"/><feMergeNode in="SourceGraphic"/></feMerge></filter></defs><g filter="url(#o)"><g transform="translate(26 14) scale(.9)">{art}{t}</g></g></svg>'''
os.makedirs('out',exist_ok=True)
for n,(a,t) in K.items():
    open(n+'.html','w').write(html(a,t)); subprocess.run(['google-chrome','--headless','--no-sandbox','--disable-gpu','--hide-scrollbars','--default-background-color=00000000','--window-size=512,512',f'--screenshot={n}.png',n+'.html'],capture_output=True)
    Image.open(n+'.png').convert('RGBA').save(f'out/{n}.webp',quality=86,method=6)
s=Image.new('RGB',(8*250,500),'#cfe6fa')
for i,n in enumerate(K): im=Image.open(f'out/{n}.webp').resize((250,250)); s.paste(im,(i%8*250,i//8*250),im)
s.save('sheet.png'); print(font,sum(os.path.getsize('out/'+f) for f in os.listdir('out')))
