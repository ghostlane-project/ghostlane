import re,sys
got=[]
for m in re.finditer(r'<node [^>]*clickable="true"[^>]*>',open('u.xml',encoding='utf-8').read()):
    b=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',m.group(0)).group(1)))); got.append(((b[1]+b[3])//2,(b[0]+b[2])//2))
n=int(sys.argv[1]); got=sorted(set(got))
if len(got)>=n: print(got[-n][1],got[-n][0])
