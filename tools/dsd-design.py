# SPDX-License-Identifier: GPL-3.0-or-later
"""Designs the noise shaping of engine/src/main/cpp/dsd.cpp and measures it in a simulation."""
import numpy as np, sys
from scipy import signal
G={5:[0,.5384693101,.9061798459],7:[0,.4058451514,.7415311856,.9491079123]}
def ntf(order,osr,hinf,band=20000,base=44100):
    edge=band/(base/2)/osr*np.pi
    th=[g*edge for g in G[order]]; z=[1.0]+[np.exp(s*1j*t) for t in th[1:] for s in (1,-1)]
    lo,hi=1e-4,.45
    w=np.linspace(0,np.pi,4000)
    for _ in range(60):
        m=(lo+hi)/2; p=signal.butter(order,m,'high',output='zpk')[1]
        h=np.abs(signal.freqz_zpk(z,p,1,w)[1]).max()
        lo,hi=(m,hi) if h<hinf else (lo,m)
    p=signal.butter(order,lo,'high',output='zpk')[1]
    return np.real(np.poly(z)),np.real(np.poly(p))
def run(b,a,u,limit=8):
    n=len(b)-1; c=b[1:]-a[1:]; e=[0.]*n; s=[0.]*n; y=np.empty(len(u)); a1=list(a[1:]); c=list(c); resets=0
    # s = (NTF-1) applied to the quantiser error: s[n]= sum c_k e[n-k] - sum a_k s[n-k]
    for i,x in enumerate(u):
        q=0.
        for k in range(n): q+=c[k]*e[k]-a1[k]*s[k]
        v=x+q; o=1. if v>=0 else -1.; er=o-v
        if abs(v)>limit: e=[0.]*n; s=[0.]*n; resets+=1
        else: e=[er]+e[:-1]; s=[q]+s[:-1]
        y[i]=o
    return y,resets
def snr(y,fs,f0,band=20000):
    n=len(y); w=signal.windows.blackmanharris(n); Y=np.abs(np.fft.rfft(y*w))**2; f=np.arange(len(Y))*fs/n
    k=int(round(f0*n/fs)); sig=Y[k-6:k+7].sum(); m=(f>15)&(f<band); m[k-6:k+7]=False; return 10*np.log10(sig/Y[m].sum())
if __name__=='__main__':
    for osr,order,h in ((64,5,1.5),(64,7,1.4),(64,7,1.5),(128,5,1.5)):
        b,a=ntf(order,osr,h); fs=44100*osr; n=1<<19; t=np.arange(n); f0=round(1000*n/fs)*fs/n
        res=[]
        for A in (.5,.7,.05): y,r=run(b,a,A*np.sin(2*np.pi*f0*t/fs)); res.append((A,round(snr(y,fs,f0),1),r))
        print(osr,order,h,res); print('  b',[float(f'{x:.17g}') for x in b]); print('  a',[float(f'{x:.17g}') for x in a])
