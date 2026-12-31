// Openings without a drawing of their own still get a home: a village built from the opening's name.
function village(key){
  const name=key.slice(2);let h=7;for(const c of name)h=(h*31+c.charCodeAt(0))%99991;const r=rnd(h+3);for(let i=0;i<5;i++)r();
  const pick=a=>a[Math.floor(r()*a.length)],[sky,far,hill,ground]=pick([[['#101a35','#345079','#e8b48a'],'#2a3f63','#22344f','#16233a'],[['#1c1433','#5a3f72','#efa98c'],'#46315d','#382750','#22183a'],[['#08222a','#2c6466','#f0c98a'],'#1f4c50','#193d42','#0f292e'],[['#241326','#7a3b50','#f5b27c'],'#5a2c43','#472338','#2b1524'],[['#0f1f1c','#3b5f4a','#e6cf8c'],'#2b4a3a','#223c30','#15271f']]);
  const walls=[['#d9a066','#ab7743'],['#b8574a','#8a3c35'],['#e6d6b8','#bda98a'],['#6f8fa3','#516d80'],['#8d6a8f','#6a4d6d'],['#7fa38a','#5c7e67']],roofs=['gable','tile','step','gable'],tops=['#3a2430','#5a2f33','#2a3350','#6b3a2c'];
  const xs=[14,84,226,300].map(x=>x+Math.round(r()*8)),b=xs.map((x,i)=>{const [c,s]=pick(walls),w=60+Math.round(r()*8),ht=62+Math.round(r()*34);return H('h'+i,x,466-ht,w,ht,c,s,pick(roofs),pick(tops),26+Math.round(r()*16),[3,2,10,15],{wt:14,wg:30})});
  const [tc,ts]=pick(walls),tall=128+Math.round(r()*46);b.push(H('t',160,466-tall,50,tall,tc,ts,pick(['cone','dome','gable','cren']),pick(tops),46,[2,4,10,18],{wt:18,wg:30,arch:1}));
  const mx=60+Math.round(r()*270),tree=x=>`<path d="M${x} 466v-14" stroke="#1a1418" stroke-width="4"/><path d="M${x} 408l14 48h-28z" fill="${ground}"/>`;
  return {name,how:'',story:'',sky,crop:[56,205,278,268],far:`<circle cx="${mx}" cy="246" r="24" fill="#fff0cf"/><path d="M0 ${400-r()*30}Q90 ${340+r()*40} 200 ${392+r()*16}T390 ${360+r()*30}V480H0z" fill="${far}"/><path d="M0 440Q110 ${400+r()*20} 230 436T390 424V480H0z" fill="${hill}"/>`,land:'',b,mid:`<path d="M0 466h390v240H0z" fill="${ground}"/>`,front:[8,150,218,382].map(tree).join('')+`<path d="M172 466q-8 60-60 140h110q-10-80-24-140z" fill="${hill}"/>`};
}
