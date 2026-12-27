// Link diagrams in source coordinates before any browser reflow.
const main=/^[#*\s-]*(?:第\s*|Q)?(\d{1,3})\s*(?:[.．](?!\d)|、|题|[:：])/
const sub=/^\s*[(（](\d+)[)）]/
const caption=/^[（(]\s*第\s*(\d+)\s*题\s*[)）]$/

function cleanTail(lines){
  const seen=new Set()
  for(const [i,line] of lines.entries()){
    const n=Number(line.match(sub)?.[1])
    if(!n) continue
    if(n===1 && seen.has(1) && seen.has(2)){
      const tail=lines.slice(i).join('\n')
      // Repeated numbering plus worked-solution language. Keep ambiguous material.
      if(/建(?:立|系)|法向量为|由此得|易得|解得/.test(tail) &&
        /∴|\\therefore|所以|故可得|易得/.test(tail) &&
        !/解析|参考答案|例题|^#|^【|^解[:：]/m.test(tail))
        return lines.slice(0,i).concat(lines.slice(i).filter(s=>caption.test(s)))
    }
    seen.add(n)
  }
  return lines
}

export function visualSize(block) {
  const [x,y,r,b]=block.box
  const w=r-x, h=b-y
  const table=block.kind==='table'
  const width=Math.max(1,Math.min(704,w*704,table ? (block.chars ? block.chars*16 : 478) : 704))
  const beside=table ? width<=202 && width/block.aspect<=240
    : ['image','chart'].includes(block.kind) && w<.52 && w*h<.105 && !(w/h>2.25 && w>.36)
  return {beside,width:Math.round(1308*width/704)}
}

export function planPage({rows=[],blocks},text,clean=false){
  const groups=[]
  const used=new Set()
  let current
  for(const line of text.split(/\r?\n/).filter(s=>s.trim())){
    const id=line.match(main)?.[1]
    if(id || /^题型 *[二2２]/.test(line.trim()) || !current?.id || /^#{1,4}\s/.test(line)){
      const row=id && rows.find(r=>!used.has(r)&&r[0].match(main)?.[1]===id)
      if(row) used.add(row)
      current={id,row,lines:[],side:[],below:[]}
      groups.push(current)
    }
    current.lines.push(line)
  }
  if(!groups.length) groups.push({lines:[],side:[],below:[]})
  const questions=groups.filter(g=>g.id)
  const left=questions.filter(g=>g.row && g.row[1]<.28 && g.row[3]<.56)
  const right=questions.filter(g=>g.row && g.row[1]>=.44 && g.row[1]<.73)
  const pivot=groups.indexOf(right[0])
  const double=left.length>=2 && right.length>=2 && left.every(g=>groups.indexOf(g)<pivot)
  if(double){
    const heading=groups.findIndex((g,i)=>i>groups.indexOf(left.at(-1)) && i<pivot && /^题型 *[二2２]/.test(g.lines[0].trim()))
    groups.forEach((g,i)=>{g.column=i<(heading<0?pivot:heading)?1:2})
  }
  const weight=b=>b.jpeg?0:Math.max(.01,(b.box[2]-b.box[0])*(b.box[3]-b.box[1]))
  const total=blocks.reduce((s,b)=>s+weight(b),0)
  const count=groups.reduce((s,g)=>s+g.lines.length,0)
  let before=0
  for(const [index,b] of blocks.entries()){
    if(!b.jpeg){before+=weight(b);continue}
    const [l,t,r,bottom]=b.box
    const x=(l+r)/2
    const near=rows.filter(a=>caption.test(a[0].trim()) && a[2]>=bottom-.025 &&
      a[2]<bottom+.055 && Math.abs((a[1]+a[3])/2-x)<.16)
    const label=near.length===1 && near[0][0].trim().match(caption)[1]
    const matches=questions.filter(g=>g.id===label)
    const above=questions.filter(g=>(!double || g.column===(x<.5?1:2)) && g.row && g.row[2]<=t+.032 && g.row[1]<=x+.04)
      .sort((a,b)=>b.row[2]-a.row[2])
    let pos=Math.max(0,Math.round(count*before/(total||1))-1)
    const fallback=groups.find(g=>(pos-=g.lines.length)<0)||groups.at(-1)
    const group=matches.length===1?matches[0]:above[0]||fallback
    const side=!double && group.id && visualSize(b).beside
    group[side?'side':'below'].push(index)
  }
  for(const g of questions) if(clean) g.lines=cleanTail(g.lines)
  return groups
}
