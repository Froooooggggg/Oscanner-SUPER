// Cut once at a measured gap, never through a known text line or figure.
export async function recoverPage(layout,image,signal,recognize,split){
  const {rows,blocks}=layout
  const occupied=[...rows.map(r=>[r[2],r[4]]),...blocks.filter(b=>b.jpeg).map(b=>[b.box[1],b.box[3]])]
  const cuts=[]
  for(let i=30;i<=70;i++){
    const y=i/100
    if(!rows.some(r=>r[4]<y)||!rows.some(r=>r[2]>y)) continue
    const margin=Math.min(...occupied.map(([top,bottom])=>Math.max(top-y,y-bottom)))
    if(margin>.002) cuts.push({y,score:margin-.1*Math.abs(y-.5)})
  }
  if(cuts.length){
    const y=cuts.sort((a,b)=>b.score-a.score)[0].y
    try{
      const halves=await split(image,signal,y)
      const parts=[]
      for(const jpeg of halves) parts.push(await recognize(Buffer.from(jpeg,'base64'),signal))
      if(parts.length===2) return {text:parts.join('\n'),mode:'split'}
    }catch(error){
      if(!['truncated','empty'].includes(error.message)) throw error
    }
  }
  const lines=rows.filter(([,l,t,r,b])=>!blocks.some(block=>{
    if(!block.jpeg) return false
    const [x,y,right,bottom]=block.box
    return x<=(l+r)/2 && (l+r)/2<=right && y<=(t+b)/2 && (t+b)/2<=bottom
  }))
  // Only split two columns when a clear central gutter separates substantial lines.
  const wide=lines.filter(r=>r[3]-r[1]>.19)
  const gutter=[.50,.48,.52,.46,.54].find(x=>
    wide.filter(r=>r[3]<=x+.005).length>=4 &&
    wide.filter(r=>r[1]>=x-.005).length>=4 &&
    !lines.some(r=>r[1]<x-.005 && r[3]>x+.005))
  if(gutter){
    const column=r=>(r[1]+r[3])/2<gutter?0:1
    lines.sort((a,b)=>column(a)-column(b)||a[2]-b[2])
  }
  return {text:lines.map(r=>r[0]).join('\n'),mode:lines.length?'rows':'scan'}
}
