import os, sys
OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
BG="#0A0E14"; SURF="#131A24"; ALT="#1B2431"; GOLD="#E6C27A"; GOLDD="#D4B26A"; TXT="#F5F1E8"; SEC="#A9B1BF"
DIV="#253042"; OK="#5FD38D"; DANGER="#FF6B6B"; BTN="#1A1406"; FB="#1877F2"; WA="#25D366"; TG="#2AABEE"; IG="#E1306C"
W,H=380,800
F='font-family="Roboto, Segoe UI, Helvetica, Arial, sans-serif"'
def esc(s): return s.replace("&","&amp;").replace("<","&lt;")
def t(x,y,s,size=14,col=TXT,w="normal",anchor="start"):
    return f'<text x="{x}" y="{y}" {F} font-size="{size}" fill="{col}" font-weight="{w}" text-anchor="{anchor}">{esc(s)}</text>'
def card(x,y,w,h,r=16,stroke=None):
    s=f' stroke="{stroke}" stroke-width="1"' if stroke else ''
    return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="url(#card)"{s}/>'
ICONS={
 "bolt":"M7 2v11h3v9l7-12h-4l4-8z",
 "ai":"M12 2l2.4 6.6L21 11l-6.6 2.4L12 20l-2.4-6.6L3 11l6.6-2.4z",
 "data":"M4 4h16v4H4zm0 6h16v4H4zm0 6h16v4H4z",
 "rules":"M3 5h18v2H3zm0 6h18v2H3zm0 6h12v2H3z",
 "stats":"M4 20h4V10H4zm6 0h4V4h-4zm6 0h4v-7h-4z",
 "clock":"M12 2a10 10 0 100 20 10 10 0 000-20zm1 5h-2v6l5 3 1-1.7-4-2.3z",
 "gear":"M19.4 13a7.5 7.5 0 000-2l2.1-1.6-2-3.5-2.5 1a7.4 7.4 0 00-1.7-1L15 3h-4l-.4 2.7a7.4 7.4 0 00-1.7 1l-2.5-1-2 3.5L6.6 11a7.5 7.5 0 000 2l-2.1 1.6 2 3.5 2.5-1a7.4 7.4 0 001.7 1L11 21h4l.4-2.7a7.4 7.4 0 001.7-1l2.5 1 2-3.5zM13 15.5a3.5 3.5 0 110-7 3.5 3.5 0 010 7z",
 "pause":"M6 5h4v14H6zm8 0h4v14h-4z",
 "search":"M15.5 14h-.8l-.3-.3A6.5 6.5 0 109.5 16a6.5 6.5 0 004.2-1.6l.3.3v.8l5 5 1.5-1.5zm-6 0a4.5 4.5 0 110-9 4.5 4.5 0 010 9z",
 "more":"M12 8a2 2 0 100-4 2 2 0 000 4zm0 2a2 2 0 100 4 2 2 0 000-4zm0 6a2 2 0 100 4 2 2 0 000-4z",
 "copy":"M16 1H4a2 2 0 00-2 2v14h2V3h12zm3 4H8a2 2 0 00-2 2v14a2 2 0 002 2h11a2 2 0 002-2V7a2 2 0 00-2-2zm0 16H8V7h11z",
 "trash":"M6 19a2 2 0 002 2h8a2 2 0 002-2V7H6zM8 9h8v10H8zm7.5-5l-1-1h-5l-1 1H5v2h14V4z",
 "info":"M11 7h2v2h-2zm0 4h2v6h-2zm1-9a10 10 0 100 20 10 10 0 000-20zm0 18a8 8 0 110-16 8 8 0 010 16z",
 "plus":"M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6z",
 "back":"M20 11H7.8l5.6-5.6L12 4l-8 8 8 8 1.4-1.4L7.8 13H20z",
}
def icon(name,x,y,size=20,col=GOLD):
    k=size/24
    fr=' fill-rule="evenodd"' if name=="clock" else ''
    return f'<path transform="translate({x},{y}) scale({k})" d="{ICONS[name]}" fill="{col}"{fr}/>'
def circle_icon(cx,cy,glyph):
    return f'<circle cx="{cx}" cy="{cy}" r="18" fill="{ALT}" stroke="{GOLD}" stroke-opacity="0.5"/>'+icon(glyph,cx-10,cy-10,20)
def switch(x,y,on=True):
    if on: return f'<rect x="{x}" y="{y}" width="40" height="22" rx="11" fill="{GOLD}" fill-opacity="0.55"/><circle cx="{x+29}" cy="{y+11}" r="9" fill="{GOLD}"/>'
    return f'<rect x="{x}" y="{y}" width="40" height="22" rx="11" fill="{DIV}"/><circle cx="{x+11}" cy="{y+11}" r="9" fill="{SEC}"/>'
def frame(title, body, actionbar=None):
    defs=f'''<defs><linearGradient id="card" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{ALT}"/><stop offset="1" stop-color="{SURF}"/></linearGradient>
<linearGradient id="hero" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#16202E"/><stop offset="1" stop-color="#080B11"/></linearGradient></defs>'''
    head=f'<rect width="{W}" height="{H}" rx="34" fill="{BG}"/>'
    status=t(24,30,"07:27",12,SEC,"bold")+f'<rect x="{W-44}" y="20" width="20" height="10" rx="2" fill="none" stroke="{SEC}"/><rect x="{W-42}" y="22" width="13" height="6" fill="{SEC}"/>'
    ab=""
    if actionbar:
        ab=f'<rect x="0" y="40" width="{W}" height="52" fill="#0E141D"/>'+icon("back",16,54,24,TXT)+t(56,72,actionbar,18,GOLD,"bold")
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">{defs}{head}{status}{ab}{body}<rect x="150" y="{H-14}" width="80" height="4" rx="2" fill="{SEC}" fill-opacity="0.4"/></svg>'

# 1 Dashboard
b=f'<rect x="0" y="40" width="{W}" height="150" fill="url(#hero)"/><rect x="0" y="189" width="{W}" height="1" fill="{GOLD}" fill-opacity="0.6"/>'
b+=t(24,92,"AutoChat FC",26,GOLD,"bold")+t(24,116,"Asisten balas chat otomatis untuk toko Anda",12.5,SEC)
b+=f'<rect x="24" y="134" width="196" height="30" rx="15" fill="{OK}" fill-opacity="0.14" stroke="{OK}" stroke-opacity="0.5"/>'+t(38,154,"● Aktif dan siap membalas",12.5,OK,"bold")
y=206
b+=card(16,y,W-32,78)+circle_icon(52,y+39,"bolt")+t(82,y+34,"Balas otomatis",16,TXT,"bold")+t(82,y+55,"Aktif: chat masuk dibalas otomatis",12,SEC)+switch(W-72,y+28,True)
y+=92
b+=f'<rect x="16" y="{y}" width="{W-32}" height="48" rx="14" fill="none" stroke="{GOLD}"/>'+icon("pause",W/2-78,y+14,20)+t(W/2+12,y+30,"Jeda Sementara",14.5,GOLD,"bold","middle")
y+=66; b+=t(20,y,"CARA MEMBALAS",11,GOLDD,"bold")
y+=12
for g,ti,de in [("ai","Balasan AI (Gemini)","Jawab pembeli seperti admin sungguhan"),("data","Balasan Tanpa AI","Jawab dari stok, data produk, template")]:
    b+=card(16,y,W-32,70)+circle_icon(52,y+35,g)+t(82,y+30,ti,15,TXT,"bold")+t(82,y+50,de,11.5,SEC)+t(W-30,y+42,"›",26,GOLD,"bold","end"); y+=82
y+=10; b+=t(20,y,"MENU",11,GOLDD,"bold"); y+=12
tw=(W-32-12)/2
for i,(g,ti,de) in enumerate([("rules","Kelola Rule","Kata kunci dan balasan"),("stats","Statistik","Kinerja balasan"),("clock","Aktivitas Terakhir","Riwayat pesan dan balasan"),("gear","Pengaturan","Atur cara kerja aplikasi")]):
    x=16+(i%2)*(tw+12); yy=y+(i//2)*104
    b+=card(x,yy,tw,92)+circle_icon(x+32,yy+30,g)+t(x+16,yy+68,ti,14,TXT,"bold")+t(x+16,yy+84,de,10.5,SEC)
open(f"{OUT}/01-dashboard.svg","w").write(frame("",b))

# 2 Rule list
b=icon("search",W-80,54,24,TXT)+icon("more",W-40,54,24,TXT)
x=14
for lab,col in [("Semua",None),("FB",FB),("WA",WA),("TG",TG),("IG",IG)]:
    w=62 if lab=="Semua" else 58
    sel=lab=="Semua"
    b+=f'<rect x="{x}" y="104" width="{w}" height="32" rx="16" fill="{GOLD if sel else SURF}" stroke="{GOLD if sel else DIV}"/>'
    if col: b+=f'<circle cx="{x+16}" cy="120" r="6" fill="{col}"/>'+t(x+38,125,lab,12.5,TXT,"bold","middle")
    else: b+=t(x+w/2,125,lab,12.5,BTN,"bold","middle")
    x+=w+8
rules=[("harga, berapa, brp","Halo kak {nama}, harga K102 Rp 1.250.000 sudah termasuk ongkir Jogja-Solo.","Mirip · Aktif",[FB,WA],True),
("ready?, masih ada?","Ready kak, bisa COD di Prambanan atau kirim hari ini.","Sama persis · Aktif",[FB,WA,IG],True),
("lokasi*","Toko kami di Jogja dan Solo, titik ambil di Prambanan.","Pola * · Aktif",[FB],True),
("ready?, masih ada?","Ready kak, bisa COD di Prambanan atau kirim hari ini.","Sama persis · Nonaktif",[FB,WA,IG],False)]
y=150
for trg,rep,meta,plats,on in rules:
    op='' if on else ' opacity="0.55"'
    b+=f'<g{op}>'+card(12,y,W-24,118)+t(28,y+28,trg,15.5,TXT,"bold")+switch(W-68,y+12,on)
    l1,l2="",""
    for wd in rep.split():
        if len(l1)+len(wd)<46 and not l2: l1=(l1+" "+wd).strip()
        else: l2=(l2+" "+wd).strip()
    b+=t(28,y+52,l1,12.5,SEC)+t(28,y+70,l2,12.5,SEC)
    b+=t(28,y+100,meta,11.5,GOLD)
    px=28+len(meta)*6.2+8
    for c in plats: b+=f'<circle cx="{px}" cy="{y+96}" r="7" fill="{c}"/>'; px+=18
    b+=icon("copy",W-90,y+86,20,SEC)+icon("trash",W-52,y+86,20,DANGER)+'</g>'
    y+=130
b+=f'<rect x="{W-152}" y="{H-90}" width="132" height="52" rx="16" fill="{GOLD}"/>'+icon("plus",W-138,H-76,22,BTN)+t(W-76,H-58,"Rule Baru",15,BTN,"bold","middle")
open(f"{OUT}/02-kelola-rule.svg","w").write(frame("",b,"Kelola Rule"))

# 3 Rule edit
y=108
b=t(20,y,"PLATFORM",11,GOLDD,"bold"); y+=10
b+=card(14,y,W-28,58)
x=26
for lab,on in [("Facebook",True),("WhatsApp",True),("Telegram",False),("Instagram",False)]:
    b+=f'<rect x="{x}" y="{y+20}" width="16" height="16" rx="4" fill="{GOLD if on else "none"}" stroke="{GOLD if on else SEC}"/>'
    if on: b+=f'<path d="M{x+3.5} {y+28} l3.5 3.5 l6 -7" stroke="{BTN}" stroke-width="2.2" fill="none"/>'
    b+=t(x+21,y+33,lab,11.5,TXT); x+=84
y+=74; b+=t(20,y,"TEKS PEMICU",11,GOLDD,"bold"); y+=10
b+=f'<rect x="14" y="{y}" width="{W-28}" height="64" rx="12" fill="#0F151E" stroke="{GOLD}"/>'+t(28,y+26,"harga",14)+t(28,y+46,"berapa",14)
y+=80; b+=t(20,y,"CARA COCOK",11,GOLDD,"bold"); y+=10
b+=card(14,y,W-28,128)
for i,(lab,sel) in enumerate([("Sama persis",False),("Pola bintang (*)",False),("Mirip (salah ketik tetap cocok)",True),("RegEx (untuk ahli)",False)]):
    yy=y+24+i*28
    b+=f'<circle cx="32" cy="{yy}" r="8" fill="none" stroke="{GOLD if sel else SEC}" stroke-width="2"/>'
    if sel: b+=f'<circle cx="32" cy="{yy}" r="4" fill="{GOLD}"/>'
    b+=t(50,yy+5,lab,13,TXT)+icon("info",W-52,yy-9,18,SEC)
y+=144; b+=t(20,y,"TEKS BALASAN",11,GOLDD,"bold"); y+=10
b+=f'<rect x="14" y="{y}" width="{W-28}" height="72" rx="12" fill="#0F151E" stroke="{DIV}"/>'+t(28,y+26,"Halo kak {nama}, harga K102 Rp 1.250.000",13)+t(28,y+46,"sudah termasuk ongkir Jogja-Solo.",13)
y+=86
b+=f'<rect x="14" y="{y}" width="{W-28}" height="40" rx="12" fill="none" stroke="{DIV}"/>'+t(28,y+25,"Kirim balasan:",12.5,SEC)+"".join(f'<circle cx="{cx}" cy="{y+20}" r="6" fill="none" stroke="{GOLD if i==0 else SEC}" stroke-width="2"/>'+(f'<circle cx="{cx}" cy="{y+20}" r="3" fill="{GOLD}"/>' if i==0 else "")+t(cx+12,y+25,lab,12.5,TXT) for i,(cx,lab) in enumerate([(132,"Pertama"),(210,"Semua"),(282,"Acak")]))
y+=56
b+=f'<rect x="14" y="{y}" width="{W-28}" height="52" rx="14" fill="{GOLD}"/>'+t(W/2,y+32,"Simpan",15.5,BTN,"bold","middle")
y+=62
b+=f'<rect x="14" y="{y}" width="{W-28}" height="52" rx="14" fill="none" stroke="{DANGER}"/>'+t(W/2,y+32,"Hapus",15.5,DANGER,"bold","middle")
open(f"{OUT}/03-atur-rule.svg","w").write(frame("",b,"Atur Rule"))

# 4 Delete confirm over rule edit (dialog)
b=f'<path d="M0 40H{W}V{H-34}a34 34 0 01-34 34H34a34 34 0 01-34-34z" fill="#000" fill-opacity="0.55"/>'
b+=f'<rect x="28" y="290" width="{W-56}" height="190" rx="20" fill="{SURF}" stroke="{DIV}"/>'
b+=t(52,334,"Hapus rule?",19,TXT,"bold")+t(52,366,"Rule \"harga\" akan dihapus permanen.",13.5,SEC)
b+=t(W-150,450,"Batal",14.5,GOLD,"bold","middle")+t(W-70,450,"Hapus",14.5,GOLD,"bold","middle")
open(f"{OUT}/04-konfirmasi-hapus.svg","w").write(frame("",b,"Atur Rule"))
print("ok")
