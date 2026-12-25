import sys,zipfile
# copia el APK sin lib/ ni firma, con lo no comprimido alineado a 4
a,b=sys.argv[1:]; zi=zipfile.ZipFile(a)
with zipfile.ZipFile(b,'w') as zo:
    for i in zi.infolist():
        if i.filename.startswith(('lib/','META-INF/')): continue
        n=zipfile.ZipInfo(i.filename,(1981,1,1,1,1,2)); n.compress_type=i.compress_type; n.external_attr=i.external_attr
        if i.compress_type==0:
            o=zo.fp.tell()+30+len(n.filename.encode()); n.extra=b'\0'*((-o)%4)
        zo.writestr(n,zi.read(i))
