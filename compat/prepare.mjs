// Download verified development inputs only. Nothing in a PCL instance is modified.
import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {fileURLToPath} from 'node:url';
process.chdir(fileURLToPath(new URL('..',import.meta.url)));
const pcl=(process.env.PCL_ROOT || 'D:/app/pcl2/.minecraft').replaceAll('\\','/');
const versions={
  '26.2':['1.19.0','eca6e2fdf43c6657fe9fea10a8f9a7572d78dc91ad389b998b808bd28fa5b5d1','DObWGuFb','6SxL1vUL','BnTeF91q','tYTaNv6M'],
  '26.1':['1.18.0','beec850e73591ab1dc81cb359d1d224ef3230a35d21dc6e72f8e8d287e7b79d2','eWibLX0f','aH9GKnoY','DbwDFxI9','CKhti9T9'],
  '1.21.11':['1.17.0','a1646893c2a6338ea6bf1a3bdecf2cd743ede61e31a4324bd79a82f3d03360f9','aBAd8A8F','GonKJCVX','LqY0Qpks','fgxpDAZu']
};
const cache='build/targets', hash=(b,alg)=>createHash(alg).update(b).digest('hex');
const valid=(p,d,a='sha1')=>fs.existsSync(p)&&(!d||hash(fs.readFileSync(p),a)===d);
async function get(url,p,d,a='sha1'){
  if(valid(p,d,a)) return p;
  fs.mkdirSync(path.dirname(p),{recursive:true});
  for(let i=0;i<4;i++) try {
    const r=await fetch(url,{headers:{'User-Agent':'AutoStock/FabricCompatibility'},signal:AbortSignal.timeout(90000)});
    if(!r.ok) throw Error(r.status+' '+url);
    const buf=Buffer.from(await r.arrayBuffer());
    if(d&&hash(buf,a)!==d) throw Error('Checksum mismatch '+p+' bytes '+buf.length);
    fs.writeFileSync(p,buf);return p;
  } catch(e){console.error(e.message,e.cause?.code||''); if(i===3)throw e;}
}
const json=p=>JSON.parse(fs.readFileSync(p,'utf8').replace(/^\uFEFF/,''));
const manifest=json(await get('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json',cache+'/manifest.json'));
await get('https://repo.maven.apache.org/maven2/org/jetbrains/annotations/26.0.2/annotations-26.0.2.jar',
  cache+'/annotations-26.0.2.jar','2037be378980d3ba9333e97955f3b2cde392aa124d04ca73ce2eee6657199297','sha256');
const pending=[];
for (let v of process.argv.length>2?process.argv.slice(2):Object.keys(versions)) {
  const [bar,digest,...mods]=versions[v],dir=cache+'/'+v;
  const info=manifest.versions.find(m=>m.id===v);
  const data=json(await get(info.url,dir+'/game.json',info.sha1));
  const client=data.downloads.client;
  const old=v==='1.21.11';
  const local=old?'1.21.11-Fabric_0.19.0':'26.3-Fabric_0.20.1';
  const base=pcl+'/versions/'+local+'/'+local;
  const localFile=base+'.jar';
  pending.push(async()=>{
    if(valid(localFile,client.sha1)) fs.copyFileSync(localFile,dir+'/client.jar');
    else await get(client.url,dir+'/client.jar',client.sha1);
    console.log('client',v);
  });
  if(old) {
    const map=data.downloads.client_mappings;
    pending.push(()=>get(map.url,dir+'/client.txt',map.sha1));
  }
  pending.push(()=>get('https://github.com/cabaletta/baritone/releases/download/v'+bar+'/baritone-api-fabric-'+bar+'.jar',dir+'/mods/baritone.jar',digest,'sha256'));
  for(const id of mods)pending.push(async()=>{
    const m=json(await get('https://api.modrinth.com/v2/version/'+id,cache+'/modrinth/'+id+'.json'));
    if(!m.game_versions.includes(v)||!m.loaders.includes('fabric'))throw Error(id);
    const file=m.files.find(f=>f.primary)??m.files[0];
    await get(file.url,dir+'/mods/'+file.filename,file.hashes.sha512,'sha512');
  });
  const libs=[];
  for (const lib of data.libraries) {
    if(lib.rules && !lib.rules.reduce((ok,r)=>!r.os||r.os.name==='windows'?r.action==='allow':ok,false))continue;
    const a=lib.downloads.artifact;
    if(!a||a.path.includes('natives-')&&!a.path.endsWith('natives-windows.jar')) continue;
    const dest=pcl+'/libraries/'+a.path;
    if(valid(dest,a.sha1))libs.push(dest);
    else {
      const file=cache+'/libraries/'+a.path;
      pending.push(()=>get(a.url,file,a.sha1));libs.push(path.resolve(file));
    }
  }
  for(const {name} of json(base+'.json').libraries){
    if(!/^(net.fabricmc|org.ow2.asm):/.test(name))continue;
    const [group,id,n]=name.split(':');
    const file=pcl+'/libraries/'+group.replaceAll('.','/')+'/'+id+'/'+n+'/'+id+'-'+n+'.jar';
    if(!fs.existsSync(file))throw Error(file);
    libs.push(file);
  }
  fs.writeFileSync(dir+'/libs.json',JSON.stringify(libs,null,2));
}
let failed=false;
await Promise.all(Array.from({length:6},async()=>{while(pending.length)try{await pending.shift()()}catch(e){failed=true;console.error(e.message);}}));
if(failed)process.exitCode=1;
