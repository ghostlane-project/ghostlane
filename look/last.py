import re
got=[]
for m in re.finditer(r'<node [^>]*clickable="true"[^>]*>',open('u.xml',encoding='utf-8').read()):
    b=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',m.group(0)).group(1)))); got.append(((b[1]+b[3])//2,(b[0]+b[2])//2))
if got: print(max(got)[1],max(got)[0])
