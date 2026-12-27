import {planPage,visualSize} from './page-plan.mjs'
import {createRequire} from 'node:module'
import {readFile} from 'node:fs/promises'
const require=createRequire(new URL('../private/rebuild/package.json',import.meta.url))
const math=new URL('../feature/text/src/main/assets/math/',import.meta.url)

// Render only locally supplied assets; recognized text never becomes executable HTML.
export async function rebuild(layout,text,signal,clean=false){
  const groups=planPage(layout,text,clean)
  if(groups.some(g=>g.id)){
    let seen=false
    text=groups.map(g=>{
      const separator=g.id && seen?'\n':''
      if(g.id) seen=true
      return separator+g.lines.join('\n')
    }).join('\n')
  }
  const {chromium}=require('playwright-core')
  const browser=await chromium.launch({channel:'chrome',headless:true,chromiumSandbox:true})
  const close=()=>browser.close().catch(()=>{})
  signal.addEventListener('abort',close,{once:true})
  try{
    signal.throwIfAborted()
    const page=await browser.newPage({viewport:{width:1500,height:2100}})
    await page.route('**/*',async route=>{
      const url=new URL(route.request().url())
      if(url.origin!=='https://local.invalid') return route.abort()
      if(url.pathname==='/') return route.fulfill({contentType:'text/html',body:'<!doctype html><meta charset="utf-8"><body></body>'})
      if(!/^\/(katex\.min\.(js|css)|fonts\/KaTeX_[\w-]+\.woff2)$/.test(url.pathname)) return route.abort()
      return route.fulfill({body:await readFile(new URL(url.pathname.slice(1),math)),
        contentType:url.pathname.endsWith('.css')?'text/css':url.pathname.endsWith('.js')?'application/javascript':'font/woff2'})
    })
    await page.goto('https://local.invalid/')
    await page.addScriptTag({url:'/katex.min.js'})
    await page.addStyleTag({url:'/katex.min.css'})
    await page.addStyleTag({content:'body{margin:86px 96px;color:#171717;font:32px/1.65 "Microsoft YaHei",sans-serif}article{white-space:pre-wrap;overflow-wrap:anywhere;margin:0 0 .32em} img{display:block;max-width:100%;max-height:950px;margin:28px auto} .illustrated{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:22px;align-items:start;padding-bottom:48px}aside img{margin:8px auto 11px;max-height:460px;object-fit:contain} .katex{font-size:1.06em}'})
    const result=await page.evaluate(async ({groups,blocks})=>{
      const items=[]
      function addLine(line,column){
        const el=document.createElement('article')
        column.append(el)
        const title=/^#{1,4}\s+/.test(line)
        if(title) el.style.cssText='font-weight:bold;font-size:1.32em'
        const pieces=line.replace(/^#{1,4}\s+/,'').split(/(\$\$.*?\$\$|\$[^$]+\$|\\\(.*?\\\)|\\\[.*?\\\])/g)
        pieces.forEach((part,i)=>{
          if(!(i%2)) return el.append(document.createTextNode(part))
          const span=document.createElement('span')
          const n=part.startsWith('$$')||part.startsWith('\\')?2:1
          try{window.katex.render(part.slice(n,-n),span,{output:'html',trust:false,maxExpand:500,maxSize:12})}
          catch{span.textContent=part}
          el.append(span)
        })
        items.push({line,el})
      }
      const pictures=[]
      const twoColumns=groups.some(g=>g.column===2)
      const lanes=[document.body]
      if(twoColumns){
        document.body.style.cssText='display:grid;grid-template-columns:636px 636px;gap:36px;font:28px/1.45 serif'
        for(let i=1;i<=2;i++){
          lanes[i]=document.createElement('main')
          document.body.append(lanes[i])
        }
      }
      let seenQuestion=0
      for(const group of groups){
        const section=document.createElement('section')
        const column=document.createElement('div')
        const gallery=document.createElement('aside')
        lanes[group.column||0].append(section)
        const strip=document.createElement('div')
        strip.style.cssText='display:flex;align-items:center;justify-content:center'
        const sum=group.below.reduce((n,index)=>n+blocks[index].displayWidth,0)
        section.append(column)
        if(group.id && seenQuestion===(group.column||1)) section.style.paddingTop=twoColumns?'0.85em':'1.65em'
        if(group.id) seenQuestion=group.column||1
        if(group.side.length){
          section.className='illustrated'
          section.append(gallery)
          // Reserve writing room under BOTH columns for multi-part proofs.
          if(group.lines.some(line=>/^\s*[(（]2[)）]/.test(line)))
            section.style.paddingBottom='210px'
        }
        for(const line of group.lines){
          if(twoColumns && group.below.length && !strip.parentNode && /^[AＡ][.、．]/.test(line.trim())) column.append(strip)
          addLine(line,column)
        }
        if(twoColumns && group.below.length && !strip.parentNode) column.append(strip)
        const sideImages=[]
        for(const index of [...group.side,...group.below]){
          const b=blocks[index]
          const img=new Image()
          img.src='data:image/jpeg;base64,'+b.jpeg
          if(group.side.includes(index)) gallery.append(img)
          else {
            img.style.width=b.displayWidth+'px'
            if(twoColumns) strip.append(img)
            else document.body.append(img)
          }
          pictures.push({img,index})
          await img.decode()
          const aspect=img.naturalWidth/img.naturalHeight
          if(group.side.includes(index)) sideImages.push({img,b,aspect})
          else img.style.width=Math.min(b.displayWidth*(twoColumns?Math.min(1,630/sum):1),950*aspect)+'px'
        }
        if(sideImages.length){
          const diagrams=sideImages.filter(({b})=>b.kind!=='table')
          const combined=diagrams.reduce((sum,{b,aspect})=>sum+b.displayWidth/aspect,0)
          const scale=Math.min(1,249/Math.max(1,...diagrams.map(({b})=>b.displayWidth)),344/Math.max(1,combined))
          const widths=sideImages.map(({img,b,aspect})=>{
            const width=b.kind==='table'?Math.min(b.displayWidth,446*aspect):b.displayWidth*scale
            img.style.width=width+'px'
            return width
          })
          section.style.gridTemplateColumns='minmax(0,1fr) '+Math.ceil(Math.max(...widths))+'px'
        }
      }
      pictures.sort((a,b)=>a.index-b.index)
      await document.fonts.ready
      for(const {el} of items) if(el.scrollWidth>el.clientWidth) el.style.zoom=el.clientWidth/el.scrollWidth
      const height=Math.max(2100,Math.ceil(document.body.getBoundingClientRect().bottom+90))
      if(height>14000 || document.documentElement.scrollWidth>1501) throw Error('page too large')
      const rows=items.map(({line,el})=>{
        const r=el.getBoundingClientRect()
        const range=document.createRange()
        range.selectNodeContents(el)
        const ink=range.getBoundingClientRect()
        return [line,Math.max(0,ink.left/1500),r.top/height,Math.min(1,ink.right/1500),r.bottom/height,1]
      })
      const figures=pictures.map(({img,index})=>{
        const r=img.getBoundingClientRect()
        return {index,table:blocks[index].kind==='table',beside:groups.some(g=>g.side.includes(index)),box:[r.left/1500,r.top/height,r.right/1500,r.bottom/height]}
      })
      return {height,rows,figures,twoColumns}
    },{groups,blocks:layout.blocks.map(b=>b.jpeg?{...b,displayWidth:visualSize(b).width}:b)})
    await page.setViewportSize({width:1500,height:result.height})
    const jpeg=await page.screenshot({type:'jpeg',quality:95,clip:{x:0,y:0,width:1500,height:result.height},captureBeyondViewport:true})
    return {version:1,twoColumns:result.twoColumns,jpeg:jpeg.toString('base64'),text,rows:result.rows,turn:0,sourceTurn:layout.turn,figures:result.figures,
      blocks:layout.blocks.map(({jpeg,...block})=>block)}
  }finally{signal.removeEventListener('abort',close);await close()}
}
