import {spawn} from 'node:child_process'
import {fileURLToPath} from 'node:url'
const local=path=>fileURLToPath(new URL(path,import.meta.url))
export function locate(image,signal,rebuild=false,clean=false){
  return worker(image,signal,[...(rebuild?['--rebuild']:[]),...(clean?['--clean']:[])])
}
export function splitPage(image,signal,y){
  return worker(image,signal,['--split',String(y)])
}
function worker(image,signal,args){
  return new Promise((resolve,reject)=>{
    const child=spawn(local('../private/layout-env/Scripts/python.exe'),['-I',local('layout.py'),...args],{
      signal,timeout:45000,windowsHide:true,stdio:['pipe','pipe','ignore']})
    const chunks=[]
    const fail=()=>reject(Error('layout'))
    child.on('error',fail)
    child.stdin.on('error',fail)
    child.stdout.on('data',chunk=>chunks.push(chunk))
    child.on('close',code=>{
      if(code!==0) return fail()
      try{resolve(JSON.parse(Buffer.concat(chunks).toString()))}catch{fail()}
    })
    child.stdin.end(image)
  })
}

const number=/^\s*(?:第|Q)?[(（]?(\d{1,3})\s*[.．、:：)）题]/
const clean=s=>s.toLowerCase().replace(/[^\p{L}\p{N}]/gu,'')
function similarity(a,b){
  const chunks=s=>new Set(Array.from({length:Math.max(0,s.length-1)},(_,i)=>s.slice(i,i+2)))
  const x=chunks(a.slice(0,24)), y=chunks(b.slice(0,24))
  let common=0
  for(const piece of x) if(y.has(piece)) common++
  return common/Math.max(6,Math.min(x.size,y.size))
}

// Assign each measured row at most once. Never guess a location from a missing number.
export function matchQuestions(text,rows){
  const used=new Set(), found=[], expected=[]
  for(const raw of text.split('\n')){
    const line=raw.replace(/^[#*\s-]+/,'')
    const m=line.match(number)
    if(!m) continue
    const n=Number(m[1])
    if(!n) continue
    expected.push(n)
    const stem=clean(line.slice(m[0].length))
    const candidates=[]
    for(const row of rows){
      if(used.has(row)||row[1]>.74) continue
      const hit=row[0].match(number)
      const same=hit && Number(hit[1])===n
      const score=similarity(stem,clean(row[0].replace(number,'')))
      if(same||score>=.65) candidates.push({row,score:score+(same ? .45 : 0)})
    }
    candidates.sort((a,b)=>b.score-a.score)
    if(!candidates.length || (candidates[1] && candidates[0].score-candidates[1].score<.12)) continue
    const row=candidates[0].row
    used.add(row)
    row[0]=n+'. '+row[0].replace(number,'').trim()
    found.push(n)
  }
  return {expected,found}
}
