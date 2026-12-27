import {readFileSync} from 'node:fs'
const api='http://127.0.0.1:17863/'
export const model='PaddleOCR-VL-1.8'
const key=readFileSync(process.env.OSCANNER_STATE ? process.env.OSCANNER_STATE + "/paddle.key" : new URL('../private/pc/paddle.key',import.meta.url),'utf8').trim()
const headers={Authorization:'Bearer '+key,'Content-Type':'application/json'}

async function get(path,signal=AbortSignal.timeout(5000)){
    const res=await fetch(api+path,{headers,signal})
    if(!res.ok) throw Error('backend')
    return res.json()
}
function mediaMarker(props){
  const marker=props.media_marker
  if(typeof marker!=='string'||!marker.trim()) throw Error('media_marker')
  return marker
}

export async function ready(){
  const [props,list]=await Promise.all([get('props'),get('v1/models')])
  mediaMarker(props)
  return props.modalities?.vision===true && list.data.some(item=>item.id===model)
}

export async function recognize(image,signal){
  // The loaded backend generates a new image placeholder on startup.
  const marker=mediaMarker(await get('props',AbortSignal.any([signal,AbortSignal.timeout(5000)])))
  const prompt={prompt_string:'<|begin_of_sentence|>User: '+marker+'OCR:\nAssistant:\n',
    multimodal_data:[image.toString('base64')]}
  const res=await fetch(api+'completion',{method:'POST',signal,headers,body:JSON.stringify({
    prompt,stream:false,temperature:0,n_predict:4096,cache_prompt:false,stop:['</s>']
  })})
  if(!res.ok) {
    const detail=await res.text()
    throw Error(/media marker/i.test(detail)?'media_marker':'inference')
  }
  const data=await res.json()
  if(data.stop_type==='limit'||data.truncated) throw Error('truncated')
  if(!data.content?.trim()) throw Error('empty')
  return data.content.trim()
}
