#!/usr/bin/env node
// Node 20+; requires the OS unzip command. Never extracts archive paths to disk.
import { execFileSync } from 'node:child_process';
import { resolve } from 'node:path';
import { verifyNativeEvidence } from './verification/nativeEvidenceIntegrity.mjs';
const file=process.argv[2];
if (!file) { console.error('Usage: node tools/verify-evidence.mjs evidence.zip'); process.exit(2); }
try {
  const archive=resolve(file);
  const manifest=JSON.parse(execFileSync('unzip',['-p',archive,'manifest.json'],{maxBuffer:16*1024*1024,encoding:'utf8'}));
  const result=await verifyNativeEvidence(manifest, async chunk=>{
    if (!/^media\/chunk_[0-9]+\.(wav|mp4)$/.test(chunk.file)) throw new Error('Invalid media path');
    return execFileSync('unzip',['-p',archive,chunk.file],{maxBuffer:70*1024*1024});
  });
  const transcript=execFileSync('unzip',['-p',archive,'transcript.txt'],{maxBuffer:16*1024*1024,encoding:'utf8'});
  if (transcript!==manifest.transcript) throw new Error('Transcript sidecar differs from sealed manifest');
  console.log(JSON.stringify({passed:true,...result,scope:'Local media, transcript, metadata and hash consistency. Does not establish identity, independent capture time, completeness of the original event, or legal admissibility.'},null,2));
} catch (error) { console.error(`FAILED: ${error.message}`);process.exitCode=1; }
