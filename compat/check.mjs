// Use only the generated isolated game directories, including for older clients.
import fs from 'node:fs';
import path from 'node:path';
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
process.chdir(fileURLToPath(new URL('..',import.meta.url)));
const pcl=(process.env.PCL_ROOT||'D:/app/pcl2/.minecraft').replaceAll('\\','/');
const jdk=process.env.AUTOSTOCK_JDK||'C:/Program Files/Java/jdk-25.0.5.0.2';
const versions=process.argv.slice(2);
const suite=process.env.AUTOSTOCK_CHECK_SUITE || 'maintenance';
for(const v of versions){
  if(!['26.3','26.2','26.1','1.21.11'].includes(v))throw Error(v);
  const cur=v==='26.3',dir=path.resolve('build/targets/'+v),cwd=cur?path.resolve('build/isolated'):dir+'/check';
  const cp=cur?JSON.parse(fs.readFileSync('build/args/client','utf8').split(/\r?\n/)[1]):
      [dir+'/client.jar',...JSON.parse(fs.readFileSync(dir+'/libs.json','utf8'))].join(';');
  const index=v==='1.21.11'?'29':'34';
  const options=cwd+'/options.txt';
  if(!fs.existsSync(options))fs.writeFileSync(options,'renderDistance:4\nsimulationDistance:5\nmaxFps:45\npauseOnLostFocus:false\nonboardAccessibility:false\nguiScale:2\n');
  const log=fs.openSync(cwd+'/process.log','w');
  console.log('Running '+v);
  const started=Date.now();
  const child=spawnSync(jdk+'/bin/java.exe',['-Xms512m','-Xmx3g','-XX:ActiveProcessorCount=6','-Dfile.encoding=UTF-8','-Dstdout.encoding=UTF-8','-Dstderr.encoding=UTF-8','-Duser.language=en','--enable-native-access=ALL-UNNAMED','-Dautostock.check='+suite,'-Dautostock.samples='+path.resolve('build/tests'),'-cp',cp+';'+path.resolve('build/runner'),'IsolatedClient','--username','StockCheck','--version',v,'--gameDir','.','--assetsDir',pcl+'/assets','--assetIndex',index,'--accessToken','0','--uuid','00000000000000000000000000000001','--width','900','--height','600','--disableMultiplayer','--disableChat'],{cwd,stdio:['ignore',log,log],timeout:240000});
  fs.closeSync(log);
  const check=cwd+'/check-'+suite+'.txt';
  const report=fs.existsSync(check)&&fs.statSync(check).mtimeMs>=started?fs.readFileSync(check,'utf8'):'';
  console.log(v,'exit',child.status,report.trim().split(/\r?\n/).slice(-4));
  if(child.status!==0||!report.includes('ALL PASS')||report.includes('FAIL ')){
    console.error(child.error?.message||fs.readFileSync(cwd+'/process.log','utf8').slice(-500));
    process.exitCode=1;
  }
}
