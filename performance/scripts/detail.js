import http from 'k6/http';
import {Counter,Trend} from 'k6/metrics';
const r=Number(__ENV.RATE),s=Number(__ENV.SEC),vu=Math.min(180,Math.max(12,Math.ceil(r*.06)));
const ok=new Counter('good'),fail=new Counter('bad'),ms=new Trend('totalms',true)
export const options={scenarios:{detail:{executor:'constant-arrival-rate',rate:r,timeUnit:'1s',duration:s+'s',preAllocatedVUs:vu,maxVUs:Math.min(300,vu*3),gracefulStop:'5s'}},summaryTrendStats:['avg','p(95)','p(99)','max'],thresholds:{bad:[{threshold:'count<20',abortOnFail:true,delayAbortEval:'4s'}]}};
export default function(){
 let start=Date.now(),valid=__ENV.OFFLINE==='yes';
 if(!valid){
 let x=http.get('http://127.0.0.1:19081/api/mall/seckill/activities/900001',{timeout:'3s',redirects:0});
 ms.add(Date.now()-start);
 try{let b=JSON.parse(x.body),d=b.data;
 valid=x.status===200&&b.success&&d.id===900001&&d.name==='CACHE-PERF-ONLY'&&d.status==='ONGOING'&&d.items.length===20&&d.items.every(i=>i.progressPercent===0&&!i.soldOut&&i.originalPrice==='99.00'&&i.seckillPrice==='49.00')}catch(e){valid=false}
 }
 ok.add(valid?1:0);fail.add(valid?0:1)
}
export function handleSummary(data){return { [__ENV.FILE]:JSON.stringify(data.metrics)} }
