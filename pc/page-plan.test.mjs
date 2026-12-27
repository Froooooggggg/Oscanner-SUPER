import test from 'node:test'
import assert from 'node:assert/strict'
import {planPage,visualSize} from './page-plan.mjs'
import {rebuild} from './rebuild.mjs'

const text='12. 如图，求证 $AB=CD$。\n(1) 求证\n(2) 求值\n(3) 求距离\n(1) 如图建立坐标系，设法向量为 n\n易得 x=1\n1. 下一题\n(1) 保留'
const rows=[['12. 如图',.08,.05,.45,.09],['1. 下一题',.08,.6,.47,.64]]
const blocks=[{kind:'image',box:[.65,.1,.9,.33],jpeg:'a'},{kind:'image',box:[.6,.65,.9,.88],jpeg:'b'}]

test('keep subquestions, reset numbering and respect figure captions',()=>{
  const groups=planPage({rows,blocks},text)
  assert.deepEqual(groups.map(g=>g.side),[[0],[1]])
  assert.equal(groups.flatMap(g=>g.lines).join('\n'),text)
  const caption=['（第12题）',.66,.89,.81,.91]
  assert.deepEqual(planPage({rows:[...rows,caption],blocks},text)[0].side,[0,1])
})
test('practice mode only filters repeated worked solution tails',()=>{
  const cleaned=planPage({rows,blocks},text,true)
  assert.equal(cleaned[0].lines.length,4)
  assert.equal(cleaned[1].lines.length,2)
  assert.equal(planPage({rows,blocks},text.replace('如图建立','解析：如图建立'),true)[0].lines.length,6)
})
test('rendered diagrams stay to the right and clear the next question',async()=>{
  const signal=AbortSignal.timeout(45000)
  const {jpeg}=await rebuild({blocks:[],turn:0},'△ ABC',signal)
  const page=await rebuild({rows,blocks:blocks.map(b=>({...b,jpeg})),turn:0},
    text.replace('AB=CD','AB=CD'.repeat(17)),signal,true)
  assert.equal(page.figures.length,2)
  assert.equal(page.text.includes('易得'),false)
  assert.equal(page.rows.length,6)
  assert.ok(page.text.includes('求距离\n\n1. 下一题'))
  for(const [i,{box}] of page.figures.entries()){
    const lines=i?page.rows.slice(4):page.rows.slice(0,4)
    assert.ok(lines.every(r=>r[3]<=box[0]))
    assert.ok(Math.abs(lines[0][2]-box[1])<.01)
    if(!i) assert.ok(page.rows[4][2]-box[3]>.05)
  }
})

test('size tables by glyphs and reserve rows for large or wide experimental diagrams',()=>{
  const table={kind:'table',box:[.2,.2,.6,.4],aspect:2,chars:10}
  assert.equal(visualSize(table).beside,true)
  assert.equal(visualSize({...table,chars:28}).beside,false)
  assert.ok(visualSize({...table,chars:28}).width<1308)
  assert.equal(visualSize({...table,chars:null}).beside,false)
  assert.equal(visualSize({kind:'image',box:[0,0,.55,.15]}).beside,false)
  assert.equal(visualSize({kind:'image',box:[0,0,.41,.11]}).beside,false)
  assert.equal(visualSize({kind:'image',box:[0,0,.28,.25]}).beside,true)
})

test('small pictures and tables never grow beyond their source page share',()=>{
  for(const kind of ['image','table','chart']){
    assert.equal(visualSize({kind,box:[0,0,.08,.06],aspect:1.33,chars:28}).width,105)
  }
})

test('two columns keep a figure with its own question despite a lower left question',()=>{
  const rows=[['31. A',.1,.1,.4],['32. B',.1,.5,.4],['35. C',.52,.1,.9],['36. D',.52,.4,.9]]
  const groups=planPage({rows,blocks:[{jpeg:'img',kind:'image',box:[.6,.6,.8,.7]}]},rows.map(r=>r[0]).join('\n'))
  assert.deepEqual(groups.map(g=>g.column),[1,1,2,2])
  assert.deepEqual(groups[3].below,[0])
})
