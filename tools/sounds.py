import numpy as np, subprocess, sys, os, wave
R=44100; rng=np.random.default_rng(4); out=sys.argv[1]; tmp=sys.argv[2]
def t(d): return np.arange(int(R*d))/R
def env(d,a=.003,k=6.): x=t(d); return np.minimum(x/a,1)*np.exp(-k*x/d)
def tone(f,d,k=6.,a=.003,h=(1,.3,.12)): x=t(d); return sum(g*np.sin(2*np.pi*f*(i+1)*x) for i,g in enumerate(h))*env(d,a,k)
def glide(f0,f1,d,k=5.,a=.004): x=t(d); f=f0*(f1/f0)**(x/d); return np.sin(2*np.pi*np.cumsum(f)/R)*env(d,a,k)
def noise(d,lo,hi,k=8.,a=.002):
  n=int(R*d); s=np.fft.rfft(rng.standard_normal(n)); f=np.fft.rfftfreq(n,1/R)
  s*=np.exp(-((np.log(np.maximum(f,1))-np.log((lo*hi)**.5))/(np.log(hi/lo)/2))**2); x=np.fft.irfft(s,n); return x/np.abs(x).max()*env(d,a,k)
def mix(*p):
  n=max(int(R*o)+len(x) for o,x in p); y=np.zeros(n)
  for o,x in p: i=int(R*o); y[i:i+len(x)]+=x
  return y

S={
 'card': mix((0,.8*noise(.07,1800,7000,7)),(.03,.5*noise(.09,500,2200,9)),(.035,.5*tone(150,.08,8))),
 'stack': mix(*[(i*.055,.7*noise(.07,1600,6500,7)) for i in range(3)],(.17,.6*tone(130,.12,8))),
 'draw': mix((0,.7*noise(.12,900,4200,5,.03))),
 'shuffle': mix(*[(i*.035,(.4+.3*rng.random())*noise(.06,1400,6000,8)) for i in range(12)]),
 'plus': mix((0,tone(82,.4,7,.002,(1,.5,.2))),(0,.5*noise(.09,300,1800,8)),(.0,.4*glide(300,90,.25))),
 'skip': mix((0,.6*noise(.28,700,3800,4,.09)),(.12,.4*glide(620,240,.2))),
 'reverse': mix((0,.4*glide(300,760,.2,3,.03)),(.17,.4*glide(760,300,.24,4,.02)),(0,.25*noise(.4,900,3000,3,.15))),
 'bluff': mix((0,tone(98,.7,6,.002,(1,.6,.4,.2))),(0,.9*tone(69.3,.7,5)),(0,.7*noise(.12,400,2600,7)),(.02,.3*tone(103.8,.6,6))),
 'truth': mix((0,.6*tone(587.3,.5,6)),(.09,.6*tone(880,.65,6))),
 'turn': mix((0,.8*tone(523.3,.18,8,.001,(1,.1,.4))),(.1,.7*tone(784,.25,8,.001,(1,.1,.4)))),
 'again': mix(*[(i*.07,.6*tone(f,.3,7)) for i,f in enumerate((523.3,659.3,784))]),
 'ichi': mix((0,tone(110,1.4,4,.002,(1,.7,.55,.3,.25,.12))),(0,.5*tone(163.4,1.2,4.5)),(0,.6*noise(.15,500,4000,7)),(.0,.25*tone(277,1.0,5))),
 'field': mix((0,.35*noise(.9,250,1800,3,.35)),(0,.35*tone(220,.9,3,.25)),(.12,.3*tone(329.6,.8,3,.25)),(.24,.28*tone(493.9,.7,3,.2))),
 'shield': mix((0,.7*tone(740,.5,7,.001,(1,.0,.5,.0,.4))),(0,.4*noise(.05,2500,9000,7)),(0,.4*tone(370,.4,7))),
 'out': mix(*[(i*.16,.7*tone(f,.45,5,.004,(1,.5,.3))) for i,f in enumerate((311.1,277.2,207.7))]),
 'win': mix(*[(i*.11,.55*tone(f,.6,5)) for i,f in enumerate((392,523.3,659.3,784))],(.46,.6*tone(1046.5,1.0,4.5)),(.46,.4*tone(659.3,1.0,4.5))),
 'lose': mix((0,.6*tone(392,.4,5)),(.18,.6*tone(329.6,.4,5)),(.36,.6*tone(261.6,.7,5))),
 'swap': mix((0,.45*noise(.3,800,4500,3,.1)),(0,.35*glide(330,660,.28,3,.03)),(.05,.3*glide(660,330,.28,3,.03))),
 'tick': .6*tone(1200,.05,8,.001,(1,.0,.3)),
 'no': mix((0,.6*tone(185,.12,6,.003,(1,.5,.3))),(.11,.6*tone(165,.18,6,.003,(1,.5,.3)))),
}
loud={'tick':.35,'card':.6,'draw':.45,'turn':.6,'no':.6}
for n,x in S.items():
  x=np.asarray(x); x=x/np.abs(x).max()*loud.get(n,.8); k=min(200,len(x)); x[-k:]*=np.linspace(1,0,k)
  w=f'{tmp}/{n}.wav'
  with wave.open(w,'wb') as f: f.setnchannels(1); f.setsampwidth(2); f.setframerate(R); f.writeframes((x*32767).astype('<i2').tobytes())
  subprocess.run(['ffmpeg','-v','error','-y','-i',w,'-c:a','libvorbis','-q:a','3',f'{out}/{n}.ogg'],check=True)
