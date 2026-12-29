import fcntl,struct,os,sys
# Holds a tun open, as hev does, so that the system sees its carrier; answers nothing.
f=os.open("/dev/net/tun",os.O_RDWR); fcntl.ioctl(f,0x400454ca,struct.pack("16sH22x",b"ghostlane0",0x1001)); print("held",flush=True)
while True: os.read(f,65536)
