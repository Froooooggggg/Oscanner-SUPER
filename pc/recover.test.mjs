import test from 'node:test'
import assert from 'node:assert/strict'
import {recoverPage} from './recover.mjs'
const layout={rows:[['top',0,.1,.5,.3],['bottom',0,.7,.5,.9]],blocks:[]}
const split=async()=>['YQ==','Yg==']
test('split both halves in reading order',async()=>{
  assert.deepEqual(await recoverPage(layout,null,null,b=>b.toString(),split),{text:'a\nb',mode:'split'})
})
test('discard partial transcript and reflow rows after repeated truncation',async()=>{
  const recognize=b=>{if(b.toString()==='b') throw Error('truncated'); return 'partial'}
  assert.deepEqual(await recoverPage(layout,null,null,recognize,split),{text:'top\nbottom',mode:'rows'})
})
test('avoid splitting a diagram and duplicating its labels',async()=>{
  const page={...layout,blocks:[{jpeg:'a',box:[0,.1,.8,.75]}]}
  assert.equal((await recoverPage(page,null,null,null,null)).text,'bottom')
})

test('read the left column before the right after truncation',async()=>{
  const rows=[1,2,3,4].flatMap(i=>[['L'+i,.04,i/6,.45,i/6+.04],['R'+i,.55,i/6,.95,i/6+.04]])
  const result=await recoverPage({rows,blocks:[]},null,null,()=>{throw Error('truncated')},split)
  assert.equal(result.text,'L1\nL2\nL3\nL4\nR1\nR2\nR3\nR4')
})
