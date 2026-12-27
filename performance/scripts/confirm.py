from ladder import *
import csv
def samples():
 return list(csv.reader((D/'stats.csv').open()))
def check():
 plan={}
 for m in modes:
  good=[int(x[0].split('-')[-1]) for x in samples() if x[0].startswith(m+'-') and x[-1]=='True' and x[1]=='12']
  plan[m]=max(good)
 print(plan,flush=True)
 for round in range(1,4):
  for m in modes[round-1:]+modes[:round-1]:
   r=plan[m]
   restart('seckill',m)
   trial(m,'prep'+str(round),min(r,300),30)
   if not trial(m,'confirm'+str(round),r,180):
    plan[m]=int(r*.8)
 for m in modes:
  for i in range(1,8):
   r=plan[m]
   if sum(x[0].startswith(m+'-') and x[0].endswith('-'+str(r)) and x[1]=='180' and x[-1]=='True' for x in samples())>=3:break
   restart('seckill',m)
   trial(m,'warmExtra'+str(i),min(r,300),30)
   if not trial(m,'extra'+str(i),r,180):plan[m]=int(r*.8)
 print('confirmed',plan,flush=True)
if __name__=='__main__':check()
