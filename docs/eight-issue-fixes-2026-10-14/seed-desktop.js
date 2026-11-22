(async()=>{
 const {dbService}=await import('/src/services/db.ts');const {generateEvidenceBlockchainProof}=await import('/src/services/cryptoLedger.ts');
 const bytes=new Uint8Array(8864),v=new DataView(bytes.buffer),t=new TextEncoder();
 bytes.set(t.encode('RIFF'));v.setUint32(4,bytes.length-8,true);bytes.set(t.encode('WAVEfmt '),8);v.setUint32(16,16,true);v.setUint16(20,1,true);v.setUint16(22,1,true);v.setUint32(24,44100,true);v.setUint32(28,88200,true);v.setUint16(32,2,true);v.setUint16(34,16,true);bytes.set(t.encode('data'),36);v.setUint32(40,bytes.length-44,true);
 for(let i=44;i<bytes.length;i+=2)v.setInt16(i,Math.sin((i-44)/2/44100*440*2*Math.PI)*4000,true);
 const id='desktop-backup-'+crypto.randomUUID();const row={id,title:'Disposable desktop backup regression',timestamp:Date.now(),isoTimestamp:new Date().toISOString(),duration:.1,mediaType:'audio',mimeType:'audio/wav',blobData:new Blob([bytes],{type:'audio/wav'}),chunksCount:1,totalBytes:bytes.length,transcript:[],ambientEvents:[],bookmarks:[],deviceMetadata:{userAgent:'test',networkStatus:'online'},syncStatus:'pending'};
 row.blockchain=await generateEvidenceBlockchainProof(id,row.timestamp,row.duration,row.totalBytes,1,[],[]);await dbService.saveEvidence(row);
 window.backupTestId=id;window.backupTestSeal=row.blockchain.blockHash;return {id,mediaBytes:row.totalBytes,originalSealHash:row.blockchain.blockHash};
})()
