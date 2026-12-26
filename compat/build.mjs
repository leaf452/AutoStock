// Build version-specific jars from the shared 26.3 sources without editing the checkout.
import fs from 'node:fs';
import path from 'node:path';
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {adapt} from './ports.mjs';
process.chdir(fileURLToPath(new URL('..',import.meta.url)));
const version=process.argv[2];
const targets={'26.2':['1.19.0','0.28','0.29'],'26.1':['1.18.0','0.27','0.28'],'1.21.11':['1.17.0','0.26','0.27']};
const [bar,lite,mali]=targets[version], old=version==='1.21.11';
const jdk=process.env.AUTOSTOCK_JDK||'C:/Program Files/Java/jdk-25.0.5.0.2';
const root=path.resolve('.'),dir=path.resolve('build/targets/'+version);
const read=p=>fs.readFileSync(p,'utf8');
const write=(p,s)=>{fs.mkdirSync(path.dirname(p),{recursive:true});fs.writeFileSync(p,s);};
function run(cmd,args,cwd=dir,log=''){
  let r=spawnSync(jdk+'/bin/'+cmd+'.exe',args,{cwd,encoding:'utf8',stdio:log?'pipe':'inherit',maxBuffer:8000000});
  if(r.error)throw r.error;
  if(log)write(dir+'/'+log,r.stdout+r.stderr);
  if(r.status) {
    if(log)console.error(r.stderr.slice(0,950));
    throw Error(cmd+' failed '+version+' '+log);
  }
}
const files=(d,re)=>fs.readdirSync(d,{recursive:true}).filter(f=>re.test(f)).map(f=>path.resolve(d,f));
const libs=JSON.parse(read(dir+'/libs.json'));
const mods=files(dir+'/mods',/\.jar$/);
const api=mods.find(p=>p.includes('fabric-api-'));
run('jar',['xf',api,'META-INF/jars']);
const inner=files(dir+'/META-INF/jars',/^fabric-(api-base|key-(mapping|binding)-api-v1|lifecycle-events-v1|screen-api-v1)-[\d.]+.*\.jar$/);
if(inner.length!==4)throw Error('Missing Fabric modules '+inner);
const networking=files(dir+'/META-INF/jars',/^fabric-networking-api-v1-[\d.]+.*\.jar$/);
if(networking.length!==1)throw Error('Missing Fabric networking module');
const dependencies=mods.filter(p=>p!==api).concat(inner,networking);
const cache=(process.env.GRADLE_USER_HOME||process.env.USERPROFILE+'/.gradle')+'/caches/modules-2/files-2.1/';
const toolJars=()=>[...files(cache+'net.fabricmc/tiny-remapper/0.15.0',/tiny-remapper-0\.15\.0\.jar$/),
  ...files(cache+'net.fabricmc/mapping-io/0.8.0',/mapping-io-0\.8\.0\.jar$/),...libs.filter(p=>p.includes('/org/ow2/asm/'))].join(';');
function remap(source,target,from,to,classpath=[]){
  run('java',['-Xmx2g','-XX:ActiveProcessorCount=5','-cp',toolJars(),'net.fabricmc.tinyremapper.Main',source,target,'symbols.tiny',from,to,...classpath]);
}
let game=dir+'/client.jar',deps=dependencies;
let hooks={};
if(old){
  if(!fs.existsSync(dir+'/symbols.tiny') || fs.statSync(root+'/compat/Names.java').mtimeMs>fs.statSync(dir+'/symbols.tiny').mtimeMs)
    run('java',['-cp',toolJars(),root+'/compat/Names.java',libs.find(f=>f.includes('/intermediary/'))]);
  hooks=Object.fromEntries(read(dir+'/hooks.txt').trim().split(/\r?\n/).map(l=>l.split(' ')));
  if(Object.keys(hooks).length!==10 || Object.values(hooks).some(v=>!v.startsWith('method_')))throw Error('Incomplete mixin names');
  if(!fs.existsSync(dir+'/named.jar'))remap('client.jar','named.jar','official','named');
  game=dir+'/named.jar';
  const namedDeps='deps-with-networking-named.jar';
  if(!fs.existsSync(dir+'/'+namedDeps)){
    const extract=dir+'/deps';
    fs.mkdirSync(extract,{recursive:true});
    for(let jar of dependencies)run('jar',['xf',jar,'com','net','baritone','fi'],extract);
    run('jar',['cf','deps.jar','-C',extract,'.']);
    remap('deps.jar',namedDeps,'intermediary','named');
  }
  deps=[dir+'/'+namedDeps];
}
const meta=JSON.parse(read('src/main/resources/fabric.mod.json'));
const build=dir+'/out/'+Date.now();
const checkOnly=process.argv.includes('--check-only');
const temp=build+'/java',classes=checkOnly?JSON.parse(read(dir+'/main.args').split(/\r?\n/)[8]):build+'/classes';
const annotations=path.resolve('build/targets/annotations-26.0.2.jar');
if(!fs.existsSync(annotations))throw Error('Run node compat/prepare.mjs to prepare the compile dependencies');
const cp=[game,...deps,...libs,annotations];
const compile=(src,out,name,extra=[])=>{
  for (const p of files(src,/\.java$/)) {
    const relative=path.relative(src,p);
    write(temp+'/'+name+'/'+relative,adapt(read(p),version,relative,hooks));
  }
  const args=['-encoding','UTF-8','-proc:none','--release',old?'21':'25','-Xmaxerrs','500','-d',out,'-classpath',[...extra,...cp].join(';'),...files(temp+'/'+name,/\.java$/)];
  write(dir+'/'+name+'.args',args.map(s=>'"'+s.replaceAll('\\','/')+'"').join('\n'));
  run('javac',['-J-Duser.language=en','-J-Dstderr.encoding=UTF-8','@'+name+'.args'],dir,name+'.log');
};
if(!checkOnly)compile('src/main/java',classes,'main');
const resource=build+'/resources';
fs.cpSync('src/main/resources',resource,{recursive:true});
Object.assign(meta.depends,{minecraft:version==='26.1'?'>=26.1 <=26.1.2':version,java:old?'>=21':'>=25',fabricloader:old?'>=0.19.0':'>=0.20.1',baritone:'>='+bar});
meta.suggests={litematica:lite+'.x',malilib:mali+'.x'};
if(old){
  delete meta.depends['fabric-key-mapping-api-v1'];meta.depends['fabric-key-binding-api-v1']='*';
  meta.jars.find(j=>j.file.includes('key-mapping')).file='META-INF/jars/fabric-key-binding-api-v1.jar';
  write(resource+'/autostock.mixins.json',read(resource+'/autostock.mixins.json').replace('JAVA_25','JAVA_21'));
}
write(resource+'/fabric.mod.json',JSON.stringify(meta,null,2));
fs.mkdirSync(resource+'/META-INF/jars',{recursive:true});
for(const {file} of meta.jars)fs.copyFileSync(inner.find(p=>path.basename(p).startsWith(path.basename(file,'.jar')+'-')),resource+'/'+file);
function pack(out,res,jar){
  if(old){
    run('jar',['cf',out+'.jar','-C',out,'.']);
    remap(out+'.jar',out+'-mapped.jar','named','intermediary',[...cp.slice(0,2),...(out===classes?[]:[classes])]);
    fs.copyFileSync(out+'-mapped.jar',jar);
    run('jar',['uf',jar,'-C',res,'.']);
  }else run('jar',['cf',jar,'-C',out,'.','-C',res,'.']);
  console.log('Created '+jar);
}
fs.mkdirSync('build/libs',{recursive:true});
const artifact=path.resolve('build/libs/autostock-'+meta.version+'-mc'+version+'.jar');
if(!checkOnly)pack(classes,resource,artifact);
if(checkOnly||process.argv.includes('--check')){
  const check=dir+'/check';
  fs.mkdirSync(check+'/mods',{recursive:true});
  if(!checkOnly) {
    for(const mod of mods)fs.copyFileSync(mod,check+'/mods/'+path.basename(mod));
    fs.copyFileSync(artifact,check+'/mods/autostock.jar');
  }
  compile('src/harness/java',build+'/tests','check',[classes]);
  pack(build+'/tests',path.resolve('src/harness/resources'),check+'/mods/autostock-check.jar');
}
