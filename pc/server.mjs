import {recoverPage} from './recover.mjs'
import {rebuild} from './rebuild.mjs'
import {locate,matchQuestions,splitPage} from './layout.mjs'
import http from 'node:http'
import https from 'node:https'
import fs from 'node:fs'
import {randomBytes,timingSafeEqual,X509Certificate} from 'node:crypto'
import {execFileSync} from 'node:child_process'
import {isIPv4} from 'node:net'
import {fileURLToPath} from 'node:url'
import {model,ready,recognize} from './paddle.mjs'

const host=process.argv[2]
if(!isIPv4(host)|| !/^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(host)) throw Error('Specify a private LAN IPv4 address')
const dir=process.env.OSCANNER_STATE ? process.env.OSCANNER_STATE + "/" : fileURLToPath(new URL('../private/pc/',import.meta.url))
fs.mkdirSync(dir,{recursive:true})
const keytool=process.env.JAVA_HOME+'/bin/keytool.exe'
const secret=()=>randomBytes(24).toString('hex')
if(!fs.existsSync(dir+'pass')) fs.writeFileSync(dir+'pass',secret())
const passphrase=fs.readFileSync(dir+'pass','utf8')
const key=['-keystore',dir+'service.p12','-storetype','PKCS12','-storepass:file',dir+'pass','-alias','oscanner']
if(!fs.existsSync(dir+'service.p12')) execFileSync(keytool,['-genkeypair',...key,'-keyalg','RSA','-keysize','3072','-validity','730','-dname','CN=Oscanner'])
const cert=new X509Certificate(execFileSync(keytool,['-exportcert',...key]))
const pin=cert.fingerprint256.replaceAll(':','').toLowerCase()
if(!fs.existsSync(dir+'token')) fs.writeFileSync(dir+'token',secret())
const token=fs.readFileSync(dir+'token','utf8')
const pairing=[host,pin,token].join('/')
const state={host,model,clean:false,busy:false,done:0,result:'等待手机连接',seconds:0,online:false}
async function refresh(){
  try { state.online=await ready() } catch { state.online=false }
}
await refresh()
setInterval(refresh,30000).unref()
function reply(res,status,data){
  res.writeHead(status,{'Content-Type':'application/json','Cache-Control':'no-store'})
  res.end(JSON.stringify(data))
}
const server=https.createServer({pfx:fs.readFileSync(dir+'service.p12'),passphrase,minVersion:'TLSv1.2'},async(req,res)=>{
  const auth=Buffer.from(req.headers.authorization||'')
  const expected=Buffer.from('Bearer '+token)
  if(auth.length!==expected.length||!timingSafeEqual(auth,expected)) return reply(res,401,{})
  if(req.method==='GET'&&req.url==='/health') return reply(res,200,{online:state.online,model:state.model})
  if(req.method!=='POST'||!['/ocr','/rebuild'].includes(req.url)||req.headers['content-type']!=='image/jpeg') return reply(res,400,{})
  if(state.busy||!state.online) return reply(res,503,{})
  const size=Number(req.headers['content-length'])
  if(!Number.isInteger(size)||size<3||size>12*1024*1024) return reply(res,413,{})
  state.busy=true
  state.layout=null
  const start=Date.now()
  const controller=new AbortController()
  res.on('close',()=>controller.abort())
  try{
    const data=[]
    for await(const chunk of req) data.push(chunk)
    const img=Buffer.concat(data)
    if(img.length!==size||img.readUInt16BE()!==0xffd8) throw Error('image')
    const signal=AbortSignal.any([controller.signal,AbortSignal.timeout(245000)])
    const locating=Date.now()
    const rebuilding=req.url==='/rebuild'
    const clean=rebuilding && state.clean
    const layout=await locate(img,signal,rebuilding,clean)
    const decoding=Date.now()
    let text, recovery
    const upright=layout.jpeg ? Buffer.from(layout.jpeg,'base64') : img
    try{
      text=await recognize(upright,signal)
    }catch(e){
      if(!rebuilding || !['empty','truncated'].includes(e.message)) throw e
      const recovered=await recoverPage(layout,upright,signal,recognize,splitPage)
      text=recovered.text
      recovery=recovered.mode
      if(!text && layout.masked){
        // No independent lines on a figure-only page. Keep the unmasked scan.
        state.result='纯图页，已保留原图'
        state.done++
        state.layout={turn:layout.turn,boxes:0,fallback:'visual'}
        return reply(res,200,{version:1,fallback:'visual',jpeg:img.toString('base64'),
          text:'',turn:0,sourceTurn:layout.turn,rows:[],blocks:[]})
      }
      if(!text){
        const {turn,rows,blocks}=layout
        state.result='未取得独立正文，已保留扫描页'
        state.done++
        state.layout={turn,boxes:rows.length,fallback:e.message}
        return reply(res,200,{version:1,fallback:e.message,jpeg:upright.toString('base64'),
          text:rows.map(r=>r[0]).join('\n'),turn:0,sourceTurn:turn,rows,
          blocks:blocks.map(({jpeg,...block})=>block)})
      }
    }
    const {turn,rows}=layout
    state.layout={turn,boxes:rows.length,locateMs:decoding-locating,ocrMs:Date.now()-decoding,...matchQuestions(text,rows)}
    const output=rebuilding?await rebuild(layout,text,signal,clean):{text,turn,rows}
    state.done++
    if(recovery) output.recovery=recovery
    state.result=recovery==='rows'?'已用备用文字重排，请核对公式':recovery==='split'?'已分区识别并重建':rows.length?'识别完成':'正文已识别，未定位到文字框'
    reply(res,200,output)
  }catch(error){
    const messages={layout:'电脑定位失败，请检查定位环境',media_marker:'图片标记与引擎不匹配',inference:'推理引擎拒绝了请求',empty:'模型未输出正文',truncated:'模型输出被截断',image:'图片传输不完整'}
    state.result=controller.signal.aborted?'手机已断开':(messages[error.message]||'无法完成识别，请检查推理服务')
    if(!res.destroyed) reply(res,502,{})
  }finally{state.busy=false;state.seconds=Math.round((Date.now()-start)/100)/10}
})
server.requestTimeout=25000
server.listen(17862,host)
http.createServer((req,res)=>{
  if(req.headers.host!=='127.0.0.1:17861'||req.headers['sec-fetch-site']==='cross-site') return reply(res,403,{})
  if(req.url==='/') {
    res.writeHead(200,{'Content-Type':'text/html; charset=utf-8','Content-Security-Policy':"default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'"})
    return res.end(fs.readFileSync(new URL('index.html',import.meta.url)))
  }
  if(req.url==='/status') return reply(res,200,state)
  if(req.method==='POST'&&req.headers['x-oscanner']==='1'){
    if(req.url==='/clean/on'||req.url==='/clean/off'){
      if(state.busy) return reply(res,409,{})
      state.clean=req.url==='/clean/on'
      return reply(res,200,{clean:state.clean})
    }
    if(req.url==='/pair') return reply(res,200,{pairing})
  }
  reply(res,400,{})
}).listen(17861,'127.0.0.1',()=>fs.writeFileSync(dir+'pairing',pairing))
