import { spawn } from 'node:child_process';

const procs = [
  { name: 'api', cmd: 'npm', args: ['run', 'start', '--workspace=@uch/api'] },
  { name: 'web', cmd: 'npm', args: ['run', 'preview', '--workspace=@uch/web'] },
  { name: 'viewer', cmd: 'npm', args: ['run', 'preview', '--workspace=@uch/viewer'] },
];

console.log('Starting Universal Content Hub...');
console.log('  Web App:          http://localhost:3000');
console.log('  Recipient Viewer: http://localhost:3001');
console.log('  API Server:       http://localhost:4000');

const children = procs.map((p) => {
  const child = spawn(p.cmd, p.args, { stdio: 'inherit', shell: false });
  child.on('exit', (code) => {
    if (code !== 0 && code !== null) {
      console.error(`[${p.name}] exited with code ${code}`);
    }
  });
  return child;
});

function shutdown() {
  for (const c of children) c.kill('SIGTERM');
  process.exit(0);
}

process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
