const fs = require("fs");
(async()=>{
 const {instance:{exports:e}}=await WebAssembly.instantiate(fs.readFileSync(process.argv[2]));
 if(e.verify){e.init();e.resetEvidence();for(let i=0;i<50;i++)if(e.verify(i+1))throw Error("parity frame "+i);console.log("PASS 50 mixed-update exact role bytes and hashes");}
 const N=180, median=a=>a.slice().sort((a,b)=>a-b)[a.length>>1];
 for(const scenario of ["static","ui-only"]){
  for(const method of ["baseline","optimized"].filter(k=>e[k])){
   e.init();if(e.resetEvidence)e.resetEvidence();
   let result=0n;
   for(let i=0;i<20;i++){e.mutate(scenario==="ui-only"?i:-1);result^=e[method]();}
   const times=[];
   for(let i=0;i<N;i++) {
    e.mutate(scenario==="ui-only"?i+20:-1);
    const start=performance.now();result^=e[method]();times.push(performance.now()-start);
   }
   console.log(scenario,method,"median ms",median(times).toFixed(3),"mean ms",(times.reduce((a,b)=>a+b,0)/N).toFixed(3),"digest",result.toString(16));
  }
 }
})().catch(e=>{console.error(e);process.exit(1)});
