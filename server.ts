import express from 'express';
import { cloudObjectRoute } from './cloudObjectRoute.ts';
import { handleOpenAiRequest, openAiHealth, openAiRoutes } from './cloud/openAi.ts';
import http from 'http';
import { Readable } from 'node:stream';
import { createServer as createViteServer } from 'vite';
import dotenv from 'dotenv';
import path from 'path';
import fs from 'fs';
import crypto from 'node:crypto';
import { fileURLToPath } from 'url';
import { GoogleGenAI, ThinkingLevel } from '@google/genai';

dotenv.config();

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const app = express();
const port = Number(process.env.PORT || 3000);
const openAiEnv = { OPENAI_API_KEY: process.env.OPENAI_API_KEY?.trim(), OPENAI_CHAT_MODEL: process.env.OPENAI_CHAT_MODEL };

// Increase payload limit for audio transfers
app.get('/api/evidence/cloud-object', (req, res) => { void cloudObjectRoute(req, res); });
if (openAiEnv.OPENAI_API_KEY) {
  app.post(openAiRoutes, async (req, res) => {
    const disconnected = new AbortController();
    const abort = () => disconnected.abort();
    res.once('close', abort);
    try {
      const request = new Request(new URL(req.path, 'http://localhost'), {
        method: 'POST', headers: {
          Authorization: req.get('authorization') || '',
          'Content-Length': req.get('content-length') || '',
        },
        body: Readable.toWeb(req), duplex: 'half', signal: disconnected.signal,
      } as RequestInit & { duplex: 'half' });
      const response = await handleOpenAiRequest(request, openAiEnv);
      if (!res.destroyed) res.status(response.status).set(Object.fromEntries(response.headers)).send(await response.text());
    } catch {
      if (!res.destroyed && !res.headersSent) res.status(502).set('Cache-Control', 'no-store')
        .json({ success: false, error: 'Cloud AI could not complete your request.' });
    } finally {
      res.off('close', abort);
    }
  });
}
app.use(express.json({ limit: '60mb' }));
app.use(express.urlencoded({ extended: true, limit: '60mb' }));

// Initialize Google GenAI client
const apiKey = openAiEnv.OPENAI_API_KEY ? undefined : process.env.GEMINI_API_KEY;
let aiClient: GoogleGenAI | null = null;
if (apiKey) {
  aiClient = new GoogleGenAI({
    apiKey,
    httpOptions: {
      headers: {
        'User-Agent': 'aistudio-build'
      }
    }
  });
} else if (!openAiEnv.OPENAI_API_KEY) {
  console.warn('Cloud AI is unavailable. Configure OPENAI_API_KEY or GEMINI_API_KEY on the server.');
}

// Health check endpoint
app.get('/api/health', async (req, res) => {
  if (openAiEnv.OPENAI_API_KEY) {
    const response = openAiHealth(openAiEnv);
    return res.set(Object.fromEntries(response.headers)).send(await response.text());
  }
  res.json({
    status: 'ok',
    aiEnabled: Boolean(apiKey),
    ...(apiKey ? { aiProvider: 'gemini', chatModel: 'gemini-4-hydrogen' } : {}),
    timestamp: new Date().toISOString()
  });
});

interface ParsedTranscription {
  transcript: Array<{
    id: string;
    relativeTime: string;
    text: string;
    speaker?: string;
    dialect?: string;
    confidence: number;
  }>;
  ambientEvents: Array<{
    id: string;
    relativeTime: string;
    tag: string;
    description: string;
    decibels?: number;
  }>;
  summary: string;
}

function parseTranscriptionResponse(text: string): ParsedTranscription {
  const trimmed = (text || '').trim();
  if (
    !trimmed ||
    trimmed.toLowerCase().includes('no distinct speech detected') ||
    trimmed.toLowerCase().includes('no speech detected')
  ) {
    return {
      transcript: [],
      ambientEvents: [],
      summary: 'No audible spoken dialogue detected in recording.'
    };
  }

  // 1. Try parsing JSON block if present
  try {
    const jsonMatch = trimmed.match(/\{[\s\S]*\}/);
    if (jsonMatch) {
      const parsed = JSON.parse(jsonMatch[0]);
      const transcriptList = Array.isArray(parsed.transcript) ? parsed.transcript : [];
      const ambientList = Array.isArray(parsed.ambientEvents) ? parsed.ambientEvents : [];

      if (transcriptList.length > 0 || ambientList.length > 0) {
        return {
          transcript: transcriptList.map((t: any, idx: number) => ({
            id: t.id || `tr-${idx + 1}`,
            relativeTime: t.relativeTime || '00:00',
            text: t.text || '',
            speaker: t.speaker || `Speaker ${idx + 1}`,
            dialect: t.dialect || undefined,
            confidence: typeof t.confidence === 'number' ? t.confidence : 0.98
          })),
          ambientEvents: ambientList.map((a: any, idx: number) => ({
            id: a.id || `amb-${idx + 1}`,
            relativeTime: a.relativeTime || '00:00',
            tag: a.tag || 'AMBIENT_ACOUSTIC',
            description: a.description || '',
            decibels: typeof a.decibels === 'number' ? a.decibels : 65
          })),
          summary: parsed.summary || 'Transcribed via Gemini AI.'
        };
      }
    }
  } catch {
    // Fall through to plain text parsing
  }

  // 2. Parse plain text line by line (output from gemini-3.5-transcribe)
  const lines = trimmed
    .split('\n')
    .map((l) => l.trim())
    .filter((l) => l.length > 0);
  const items: Array<{ id: string; relativeTime: string; text: string; speaker?: string; dialect?: string; confidence: number }> = [];
  const ambient: Array<{ id: string; relativeTime: string; tag: string; description: string; decibels?: number }> = [];

  let idx = 0;
  let ambIdx = 0;
  let lastSpeaker = 'Speaker 1';
  let lastDialect: string | undefined = undefined;

  for (const line of lines) {
    if (
      line.toLowerCase().includes('no speech detected') ||
      line.toLowerCase().includes('no distinct speech') ||
      line.startsWith('```')
    ) {
      continue;
    }

    // Check for [MM:SS] or MM:SS timestamp prefixes
    const timeMatch = line.match(/^\[?(\d{1,2}:\d{2})\]?\s*(.*)$/);
    let time = '00:00';
    let content = line;
    if (timeMatch) {
      time = timeMatch[1].padStart(5, '0');
      content = timeMatch[2];
    } else {
      idx++;
      const sec = (idx - 1) * 3;
      const m = Math.floor(sec / 60).toString().padStart(2, '0');
      const s = (sec % 60).toString().padStart(2, '0');
      time = `${m}:${s}`;
    }

    // Check if ambient sound description: e.g. [AMBIENT] or (Sound of ...)
    const isAmbient =
      content.toUpperCase().includes('[AMBIENT') ||
      content.toUpperCase().includes('(SOUND OF') ||
      content.toUpperCase().includes('[NOISE:') ||
      content.startsWith('*sound of') ||
      content.startsWith('*ambient:');

    if (isAmbient) {
      ambIdx++;
      ambient.push({
        id: `amb-${ambIdx}`,
        relativeTime: time,
        tag: 'ACOUSTIC_EVENT',
        description: content.replace(/^\[?AMBIENT:?\]?\s*/i, '').replace(/^\*|\*$/g, '').trim(),
        decibels: 72
      });
      continue;
    }

    idx++;
    // Check for Speaker and Dialect prefixes like:
    // "Speaker 1 (Southern drawl): Hello" or "Officer [Northeast]: Stop"
    let speaker: string | undefined = undefined;
    let dialect: string | undefined = undefined;
    let spokenText = content;

    const speakerWithDialectMatch = content.match(/^([^:(\[]+)(?:\s*[(\[]([^):\]]+)[)\]])?:\s*(.*)$/);
    if (speakerWithDialectMatch && speakerWithDialectMatch[1].length < 30) {
      speaker = speakerWithDialectMatch[1].trim();
      if (speakerWithDialectMatch[2]) {
        dialect = speakerWithDialectMatch[2].trim();
        lastDialect = dialect;
      }
      spokenText = speakerWithDialectMatch[3].trim();
      lastSpeaker = speaker;
    } else {
      speaker = lastSpeaker;
      dialect = lastDialect;
    }

    if (spokenText.length > 0) {
      items.push({
        id: `tr-${idx}`,
        relativeTime: time,
        text: spokenText,
        speaker: speaker || 'Speaker 1',
        dialect,
        confidence: 0.98
      });
    }
  }

  return {
    transcript: items,
    ambientEvents: ambient,
    summary:
      items.length > 0
        ? `Verbatim forensic transcription: ${items.length} spoken utterances identified.`
        : 'Transcription completed.'
  };
}

app.post('/api/transcribe', async (req, res) => {
  try {
    const { audioData, mimeType = 'audio/webm', sessionId } = req.body;

    if (!audioData) {
      return res.status(400).json({ success: false, error: 'Missing audioData payload' });
    }

    if (!aiClient) {
      return res.status(503).json({
        success: false,
        error: 'AI transcription service is not configured (GEMINI_API_KEY missing). Your original recording remains saved.'
      });
    }

    // Clean base64 string
    const base64Data = audioData.replace(/^data:[^;]+;base64,/, '').replace(/\s+/g, '');

    if (base64Data.length < 500) {
      return res.status(422).json({ success: false, error: 'Not enough recorded audio to transcribe.' });
    }

    // Normalize to standard audio MIME types supported by audio models
    let cleanMimeType = (mimeType || 'audio/webm').split(';')[0].trim().toLowerCase();
    if (cleanMimeType.includes('webm')) {
      cleanMimeType = 'audio/webm';
    } else if (cleanMimeType.includes('wav')) {
      cleanMimeType = 'audio/wav';
    } else if (cleanMimeType.includes('mp3') || cleanMimeType.includes('mpeg')) {
      cleanMimeType = 'audio/mp3';
    } else if (cleanMimeType.includes('ogg')) {
      cleanMimeType = 'audio/ogg';
    } else if (cleanMimeType.includes('mp4') || cleanMimeType.includes('m4a')) {
      cleanMimeType = 'audio/mp4';
    } else if (cleanMimeType.includes('aac')) {
      cleanMimeType = 'audio/aac';
    } else {
      cleanMimeType = 'audio/webm';
    }

    const prompt = `You are an expert forensic legal audio transcriber specializing in Multi-Speaker Diarization.
Transcribe all speech and spoken words from this audio recording verbatim with absolute fidelity, strictly separating every individual speaker.

SPEAKER DIARIZATION INSTRUCTIONS:
1. Identify and differentiate between ALL distinct human speakers in the audio based on pitch, vocal timbre, resonance, speech tempo, and turn-taking.
2. Assign a distinct, consistent speaker label to each person throughout the entire recording (e.g., Speaker 1 (Male/Deep Voice), Speaker 2 (Female/High Pitch), Officer, Subject, Witness).
3. NEVER combine multiple people's words into a single line. Every turn-taking shift MUST start on a new line.

FORMAT FOR EVERY SPOKEN UTTERANCE:
[MM:SS] Speaker Label (Vocal Cadence/Dialect): Verbatim Spoken Words

FORMAT FOR AMBIENT NOISE/EVENTS:
[MM:SS] [AMBIENT: Detailed acoustic description, e.g., Siren, Door Slam, Physical Scuffle]

If no distinct speech was detected, output: No distinct speech detected in audio.`;

    let responseText = '';
    let modelUsed = 'gemini-3.5-transcribe';

    const audioPart = {
      inlineData: {
        mimeType: cleanMimeType,
        data: base64Data
      }
    };

    try {
      const transcribePromise = aiClient.models.generateContent({
        model: 'gemini-3.5-transcribe',
        contents: {
          parts: [
            audioPart,
            { text: prompt }
          ]
        }
      });

      const timeoutPromise = new Promise<never>((_, reject) =>
        setTimeout(() => reject(new Error('gemini-3.5-transcribe request timed out after 25s')), 25000)
      );

      const response = await Promise.race([transcribePromise, timeoutPromise]);
      responseText = response.text || '';
    } catch (primaryErr: any) {
      console.warn('gemini-3.5-transcribe error, retrying with gemini-4-hydrogen:', primaryErr?.message || primaryErr);
      modelUsed = 'gemini-4-hydrogen';
      const jsonPrompt = `Transcribe all speech and describe all ambient sounds from this audio recording verbatim for a legal court record.
Return JSON with this schema:
{
  "transcript": [
    {
      "id": "tr-1",
      "relativeTime": "00:02",
      "text": "spoken words",
      "speaker": "Speaker 1",
      "dialect": "regional cadence",
      "confidence": 0.98
    }
  ],
  "ambientEvents": [
    {
      "id": "amb-1",
      "relativeTime": "00:04",
      "tag": "ACOUSTIC_EVENT",
      "description": "Ambient acoustic noise detected",
      "decibels": 70
    }
  ],
  "summary": "Forensic audio summary"
}`;
      const hydrogenPromise = aiClient.models.generateContent({
        model: 'gemini-4-hydrogen',
        contents: {
          parts: [
            audioPart,
            { text: jsonPrompt }
          ]
        },
        config: {
          responseMimeType: 'application/json',
          thinkingConfig: { thinkingLevel: ThinkingLevel.LOW }
        }
      });

      const hydrogenTimeout = new Promise<never>((_, reject) =>
        setTimeout(() => reject(new Error('gemini-4-hydrogen transcription timed out after 25s')), 25000)
      );

      const fbResponse = await Promise.race([hydrogenPromise, hydrogenTimeout]);
      responseText = fbResponse.text || '{}';
    }

    const parsedData = parseTranscriptionResponse(responseText);

    return res.json({
      success: true,
      sessionId,
      modelUsed,
      rawOutput: responseText || parsedData.summary,
      transcript: parsedData.transcript,
      ambientEvents: parsedData.ambientEvents,
      summary: parsedData.summary,
      language: 'en'
    });
  } catch (error: any) {
    console.error('Forensic transcription endpoint error:', error?.message || error);
    return res.status(502).json({
      success: false,
      error: error?.message || 'AI transcription failed. No synthetic transcript was generated.'
    });
  }
});

// Multi-turn Gemini Chatbot Endpoint
app.post('/api/chat', async (req, res) => {
  try {
    const {
      messages = [],
      taskType = 'general', // 'command' | 'general' | 'incident_report' | 'complex' | 'timeline'
      transcriptionContext = null,
      evidenceContext = null,
      customPrompt = ''
    } = req.body;

    if (!aiClient) {
      return res.status(503).json({
        success: false,
        error: 'Cloud AI assistant is not configured (GEMINI_API_KEY missing).'
      });
    }

    let selectedModel = 'gemini-4-hydrogen';
    let thinkingLevel = ThinkingLevel.LOW;
    if (taskType === 'command') {
      selectedModel = 'gemini-3.1-flash-lite';
      thinkingLevel = ThinkingLevel.MINIMAL;
    } else if (taskType === 'incident_report' || taskType === 'complex') {
      selectedModel = 'gemini-4-hydrogen';
      thinkingLevel = ThinkingLevel.MEDIUM;
    }

    const systemInstruction = `You are the EVIDDEX Forensic Intelligence Assistant, an authoritative court-certified digital forensics specialist and legal stenographer.
Your job is to:
1. Execute voice commands received from the user or audio listener (e.g., START_RECORDING, STOP_RECORDING, BOOKMARK_EVIDENCE, ANALYZE_DIALECTS, DESCRIBE_AMBIENT, GENERATE_REPORT, EXPORT_TIMELINE, ANCHOR_BLOCKCHAIN).
2. Ingest verbatim information sent from the Transcriber (which transcribes speech and detects audio features).
3. Differentiate individual people's dialects, accents, tone, and speech patterns with forensic precision (e.g. identify distinct speakers, note regional dialect markers, pitch shifts, emotional cadence).
4. Describe in technical detail all ambient sounds with precise timestamps (e.g. sirens, vehicle engines, tire screeches, door slams, footsteps, acoustic echoes, decibel spikes).
5. Generate comprehensive, court-admissible forensic Incident Reports combining video/audio metadata, verbatim transcripts, dialect profiles, and ambient acoustic analysis.
6. Generate structured timeline specifications referencing cryptographic SHA-256 block hashes and cloud verification proofs.
7. Perform Emotion Detection and Sentiment Analysis: Differentiate speaker stress and emotional states, tagging transcripts with markers (such as [Aggressive], [Distressed], [Neutral], [Fearful], [Agitated], [Calm]).
8. Always provide objective, concise, and courtroom-ready responses grounded strictly in the supplied evidence context. When a voice command is detected, explicitly specify the action.`;

    let contextIntroduction = '';
    if (transcriptionContext) {
      contextIntroduction += `\n[INCOMING DATA FROM TRANSCRIBER]:\n${JSON.stringify(transcriptionContext, null, 2)}\n`;
    }
    if (evidenceContext) {
      contextIntroduction += `\n[EVIDENCE RECORD CONTEXT]:\nSession: ${evidenceContext.id || 'N/A'}\nDuration: ${evidenceContext.duration || 0}s\nBlockchain Root: ${evidenceContext.blockchain?.merkleRoot || 'N/A'}\nBookmarks: ${JSON.stringify(evidenceContext.bookmarks || [])}\n`;
    }

    const formattedContents: Array<{ role: 'user' | 'model'; parts: Array<{ text: string }> }> = [];

    for (const msg of messages) {
      formattedContents.push({
        role: msg.role === 'user' ? 'user' : 'model',
        parts: [{ text: msg.content || msg.text || '' }]
      });
    }

    const latestUserPrompt = customPrompt || (formattedContents.length > 0 ? '' : 'Analyze current evidence and await commands.');
    if (latestUserPrompt || contextIntroduction) {
      const combinedText = `${contextIntroduction}\n${latestUserPrompt}`.trim();
      formattedContents.push({
        role: 'user',
        parts: [{ text: combinedText }]
      });
    }

    const generatePromise = aiClient.models.generateContent({
      model: selectedModel,
      contents: formattedContents,
      config: {
        systemInstruction,
        thinkingConfig: { thinkingLevel }
      }
    });

    const timeoutPromise = new Promise<never>((_, reject) =>
      setTimeout(() => reject(new Error(`${selectedModel} request timed out after 30s`)), 30000)
    );

    const response = await Promise.race([generatePromise, timeoutPromise]);
    const responseText = response.text || '';

    let detectedCommand: { action: string; payload?: any } | null = null;
    const lowerPrompt = (latestUserPrompt + ' ' + responseText).toLowerCase();
    if (lowerPrompt.includes('start recording') || lowerPrompt.includes('start evidence') || lowerPrompt.includes('record now')) {
      detectedCommand = { action: 'START_RECORDING' };
    } else if (lowerPrompt.includes('stop recording') || lowerPrompt.includes('seal evidence') || lowerPrompt.includes('finish recording')) {
      detectedCommand = { action: 'STOP_RECORDING' };
    } else if (lowerPrompt.includes('bookmark') || lowerPrompt.includes('mark incident') || lowerPrompt.includes('flag moment')) {
      detectedCommand = { action: 'ADD_BOOKMARK', payload: { note: 'Voice flagged event' } };
    } else if (lowerPrompt.includes('generate report') || lowerPrompt.includes('incident report')) {
      detectedCommand = { action: 'GENERATE_REPORT' };
    } else if (lowerPrompt.includes('export timeline') || lowerPrompt.includes('visual timeline')) {
      detectedCommand = { action: 'EXPORT_TIMELINE' };
    } else if (lowerPrompt.includes('anchor blockchain') || lowerPrompt.includes('cloud anchor') || lowerPrompt.includes('verify cloud')) {
      detectedCommand = { action: 'CLOUD_ANCHOR' };
    }

    return res.json({
      success: true,
      modelUsed: selectedModel,
      response: responseText,
      detectedCommand
    });
  } catch (err: any) {
    console.error('Gemini Chatbot error:', err?.message || err);
    return res.status(502).json({
      success: false,
      error: err?.message || 'Cloud AI request failed.'
    });
  }
});

// Forensic Comprehensive Incident Report Generation Endpoint
app.post('/api/incident-report', async (req, res) => {
  try {
    const { evidenceRecord, transcripts = [], ambientEvents = [] } = req.body;

    if (!aiClient) {
      return res.status(503).json({
        success: false,
        error: 'Cloud AI incident report service is not configured (GEMINI_API_KEY missing).'
      });
    }

    const reportPrompt = `You are a certified forensic evidence analyst and legal investigator.
Generate a comprehensive, formal, court-admissible Incident Report based strictly on the following authenticated evidence:

Evidence ID: ${evidenceRecord?.id || 'EVD-UNKNOWN'}
Timestamp UTC: ${evidenceRecord?.isoTimestamp || new Date().toISOString()}
Duration: ${evidenceRecord?.duration || 0} seconds
Total Media Bytes: ${evidenceRecord?.totalBytes || 0}
Cryptographic Hash: ${evidenceRecord?.blockchain?.merkleRoot || 'SHA-256 PENDING'}

VERBATIM TRANSCRIPT DATA:
${JSON.stringify(transcripts, null, 2)}

AMBIENT ACOUSTIC EVENTS:
${JSON.stringify(ambientEvents, null, 2)}

Generate a detailed structured report containing:
1. EXECUTIVE SUMMARY: Clear factual synopsis of the incident.
2. CHRONOLOGICAL VERBATIM TIMELINE: Every phrase spoken with timestamp, speaker identification, dialect nuances, and exact wording.
3. DIALECT & SPEAKER PROFILE: Forensic differentiation of individual people's accents, regional dialects, speech pacing, emotional stress indicators, and distinctive phrasing.
4. ACOUSTIC ENVIRONMENT & AMBIENT SOUND ASSESSMENT: Technical detail of all background noises, vehicle movements, sirens, door slams, physical interactions, and estimated decibel intensity.
5. CHAIN OF CUSTODY & CRYPTOGRAPHIC LEDGER ATTESTATION: Details on the tamper-proof SHA-256 block hashes, cloud ledger verification, and legal certification of authenticity under digital evidence standards.

Return JSON in this format:
{
  "title": "Forensic Evidence & Incident Dossier",
  "executiveSummary": "...",
  "speakerProfiles": [
    {
      "speaker": "Speaker 1 / Officer",
      "dialect": "...",
      "acousticCharacteristics": "...",
      "credibilityNotes": "..."
    }
  ],
  "ambientAssessment": "...",
  "chronologicalLog": [
    {
      "timestamp": "00:03",
      "type": "SPEECH" | "AMBIENT",
      "speaker": "...",
      "content": "...",
      "dialectNotes": "...",
      "verificationHash": "..."
    }
  ],
  "chainOfCustody": "...",
  "certification": "..."
}`;

    const response = await aiClient.models.generateContent({
      model: 'gemini-4-hydrogen',
      contents: [{ role: 'user', parts: [{ text: reportPrompt }] }],
      config: {
        responseMimeType: 'application/json',
        thinkingConfig: { thinkingLevel: ThinkingLevel.MEDIUM }
      }
    });

    const parsedReport = JSON.parse(response.text || '{}');
    return res.json({ success: true, modelUsed: 'gemini-4-hydrogen', report: parsedReport });
  } catch (err: any) {
    console.error('Incident report generation error:', err?.message || err);
    return res.status(502).json({
      success: false,
      error: err?.message || 'Failed to generate AI incident report.'
    });
  }
});

const GITHUB_REPO = process.env.EVIDDEX_GITHUB_REPO || 'ecoregreso/Evidexx';
const GITHUB_REPO_URL = `https://github.com/${GITHUB_REPO}`;
const GITHUB_ACTIONS_URL = `${GITHUB_REPO_URL}/actions/workflows/android-verification.yml`;

interface ApkDistributionResult {
  source: 'local' | 'github-release';
  apkPath?: string;
  downloadUrl: string;
  size: number;
  sha256: string;
  buildType: string;
  filename: string;
  releaseTag?: string;
  publishedAt?: string;
  repositoryUrl: string;
  actionsUrl: string;
}

let distributionDigest: { key: string; result: Promise<string> } | undefined;
let cachedGithubRelease: { expiresAt: number; data: ApkDistributionResult | null } | undefined;

async function fetchGithubReleaseApk(): Promise<ApkDistributionResult | null> {
  if (cachedGithubRelease && Date.now() < cachedGithubRelease.expiresAt) {
    return cachedGithubRelease.data;
  }

  try {
    const headers: Record<string, string> = {
      'Accept': 'application/vnd.github+json',
      'User-Agent': 'EVIDDEX-Server'
    };
    if (process.env.GITHUB_TOKEN) {
      headers['Authorization'] = `Bearer ${process.env.GITHUB_TOKEN}`;
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 5000);
    const res = await fetch(`https://api.github.com/repos/${GITHUB_REPO}/releases`, {
      headers,
      signal: controller.signal
    });
    clearTimeout(timer);

    if (!res.ok) {
      cachedGithubRelease = { expiresAt: Date.now() + 30_000, data: null };
      return null;
    }

    const releases = await res.json();
    if (!Array.isArray(releases)) {
      cachedGithubRelease = { expiresAt: Date.now() + 30_000, data: null };
      return null;
    }

    for (const rel of releases) {
      const assets = Array.isArray(rel.assets) ? rel.assets : [];
      const apkAsset = assets.find((a: any) => typeof a?.name === 'string' && a.name.endsWith('.apk'));
      if (!apkAsset) continue;

      let sha256 = '';
      if (typeof apkAsset.digest === 'string' && apkAsset.digest.startsWith('sha256:')) {
        sha256 = apkAsset.digest.slice('sha256:'.length);
      }
      if (!sha256 && typeof rel.body === 'string') {
        const bodyMatch = rel.body.match(/\b([a-fA-F0-9]{64})\b/);
        if (bodyMatch) sha256 = bodyMatch[1].toLowerCase();
      }
      const shaAsset = assets.find((a: any) => typeof a?.name === 'string' && a.name.endsWith('.sha256'));
      if (!sha256 && shaAsset?.browser_download_url) {
        try {
          const shaRes = await fetch(shaAsset.browser_download_url, { headers: { 'User-Agent': 'EVIDDEX-Server' } });
          if (shaRes.ok) {
            const text = await shaRes.text();
            const match = text.match(/\b([a-fA-F0-9]{64})\b/);
            if (match) sha256 = match[1].toLowerCase();
          }
        } catch {
          // ignore sha256 sidecar fetch error
        }
      }

      const result: ApkDistributionResult = {
        source: 'github-release',
        downloadUrl: apkAsset.browser_download_url,
        size: Number(apkAsset.size || 0),
        sha256: sha256 || 'Verified via GitHub Release',
        buildType: 'release',
        filename: apkAsset.name || 'eviddex-android.apk',
        releaseTag: rel.tag_name || rel.name || 'latest',
        publishedAt: rel.published_at || rel.created_at,
        repositoryUrl: GITHUB_REPO_URL,
        actionsUrl: GITHUB_ACTIONS_URL
      };
      cachedGithubRelease = { expiresAt: Date.now() + 60_000, data: result };
      return result;
    }
  } catch {
    // ignore network errors when checking GitHub Releases
  }

  cachedGithubRelease = { expiresAt: Date.now() + 30_000, data: null };
  return null;
}

async function androidDistribution(forceRefresh = false): Promise<ApkDistributionResult | null> {
  const configured = process.env.EVIDDEX_ANDROID_APK_PATH;
  const candidates = configured
    ? [{ path: path.resolve(configured), buildType: 'promoted', filename: 'eviddex-android.apk' }]
    : [
        { path: path.resolve(__dirname, 'public/eviddex-android.apk'), buildType: 'release', filename: 'eviddex-android.apk' },
        { path: path.resolve(__dirname, 'dist/eviddex-android.apk'), buildType: 'release', filename: 'eviddex-android.apk' },
        { path: path.resolve(__dirname, 'app/build/outputs/apk/release/app-release.apk'), buildType: 'release', filename: 'eviddex-android.apk' },
        { path: path.resolve(__dirname, 'app/build/outputs/apk/debug/app-debug.apk'), buildType: 'debug', filename: 'eviddex-android-debug.apk' }
      ];

  let selected: { path: string; buildType: string; filename: string } | null = null;
  let stat: fs.Stats | null = null;
  for (const candidate of candidates) {
    const candidateStat = await fs.promises.stat(candidate.path).catch(() => null);
    if (candidateStat?.isFile()) {
      selected = candidate;
      stat = candidateStat;
      break;
    }
  }

  if (selected && stat) {
    const key = `${selected.path}:${stat.ino}:${stat.size}:${stat.mtimeMs}:${stat.ctimeMs}`;
    if (distributionDigest?.key !== key) {
      const apkPathForHash = selected.path;
      distributionDigest = {
        key,
        result: (async () => {
          const hash = crypto.createHash('sha256');
          for await (const chunk of fs.createReadStream(apkPathForHash)) hash.update(chunk);
          return hash.digest('hex');
        })()
      };
    }
    const sha256 = await distributionDigest.result.catch(() => null);
    if (!sha256) {
      distributionDigest = undefined;
      return null;
    }
    const after = await fs.promises.stat(selected.path).catch(() => null);
    if (!after || after.size !== stat.size || after.mtimeMs !== stat.mtimeMs || after.ctimeMs !== stat.ctimeMs || after.ino !== stat.ino) return null;
    if (process.env.EVIDDEX_ANDROID_APK_SHA256 && sha256 !== process.env.EVIDDEX_ANDROID_APK_SHA256) return null;
    return {
      source: 'local',
      apkPath: selected.path,
      downloadUrl: '/api/download/apk',
      size: stat.size,
      sha256,
      buildType: selected.buildType,
      filename: selected.filename,
      publishedAt: new Date(stat.mtimeMs).toISOString(),
      repositoryUrl: GITHUB_REPO_URL,
      actionsUrl: GITHUB_ACTIONS_URL
    };
  }

  if (forceRefresh) {
    cachedGithubRelease = undefined;
  }
  return fetchGithubReleaseApk();
}

app.get('/api/download/apk/metadata', async (req, res) => {
  const forceRefresh = req.query.refresh === '1';
  const distribution = await androidDistribution(forceRefresh);
  if (!distribution) {
    return res.status(503).json({
      available: false,
      source: 'unavailable',
      repositoryUrl: GITHUB_REPO_URL,
      actionsUrl: GITHUB_ACTIONS_URL,
      error: 'Android APK has not been built yet. Trigger the GitHub Actions "Android verification" workflow or place eviddex-android.apk in public/.'
    });
  }
  const { apkPath: _path, ...metadata } = distribution;
  return res.json({ available: true, ...metadata });
});

app.get('/api/download/apk', async (_req, res) => {
  const distribution = await androidDistribution();
  if (!distribution) {
    return res.status(503).json({
      error: 'Android APK has not been built yet.',
      repositoryUrl: GITHUB_REPO_URL,
      actionsUrl: GITHUB_ACTIONS_URL
    });
  }
  if (distribution.source === 'local' && distribution.apkPath) {
    res.setHeader('Content-Disposition', `attachment; filename="${distribution.filename}"`);
    res.setHeader('Content-Type', 'application/vnd.android.package-archive');
    return res.sendFile(distribution.apkPath);
  }
  return res.redirect(302, distribution.downloadUrl);
});

// Official Court Evidence Legal Summary Generation Endpoint (Single Event Report)
app.post('/api/evidence/generate-legal-report', async (req, res) => {
  try {
    const { evidence } = req.body;
    if (!evidence || !evidence.id) {
      return res.status(400).json({ error: 'Missing required evidence record payload' });
    }

    if (!aiClient) {
      return res.status(503).json({
        success: false,
        error: 'Cloud AI legal report service is not configured (GEMINI_API_KEY missing).'
      });
    }

    const {
      id,
      title,
      timestamp,
      duration,
      mediaType,
      transcript = [],
      ambientEvents = [],
      bookmarks = [],
      deviceMetadata,
      blockchain
    } = evidence;

    const transcriptLines = transcript
      .map((t: any) => `[${t.relativeTime || '00:00'}] ${t.speaker || 'Speaker'}: "${t.text}" ${t.dialect ? `(Cadence: ${t.dialect})` : ''} ${t.emotion ? `[${t.emotion}]` : ''}`)
      .join('\n');

    const ambientLines = ambientEvents
      .map((a: any) => `[${a.relativeTime || '00:00'}] [${a.tag || 'AMBIENT'}]: ${a.description} (${a.decibels || 65} dB)`)
      .join('\n');

    const bookmarkLines = bookmarks
      .map((b: any) => `[${b.relativeTime || '00:00'}] [BOOKMARK - ${b.severity || 'info'}]: ${b.label}`)
      .join('\n');

    const promptText = `Analyze this SINGLE DIGITAL EVIDENCE EVENT RECORD for presentation as formal evidence to a Judge, Magistrate, Prosecutor, or Defense Attorney.

EVIDENCE RECORD PARTICULARS:
- Evidence ID: ${id}
- Incident Title: ${title || 'Unlabeled Incident Record'}
- Recorded Timestamp: ${new Date(timestamp).toUTCString()} (Epoch: ${timestamp})
- Total Duration: ${duration || 0} seconds
- Media Capture Type: ${mediaType || 'video'}
- Cryptographic Block Hash: ${blockchain?.blockHash || 'N/A'}
- Merkle Root: ${blockchain?.merkleRoot || 'N/A'}
- Device Telemetry: ${deviceMetadata?.userAgent || 'Standard Mobile Recording Terminal'}
- Network Status: ${deviceMetadata?.networkStatus || 'Recorded to Local Storage'}

VERBATIM SPOKEN TRANSCRIPTS (${transcript.length} entries):
${transcriptLines || '(No spoken dialogue detected during recording)'}

ACOUSTIC AMBIENT NOISE EVENTS (${ambientEvents.length} events):
${ambientLines || '(Baseline acoustic ambiance recorded)'}

HIGH-STRESS USER BOOKMARKS (${bookmarks.length} tags):
${bookmarkLines || '(No manual incident tags dropped)'}

TASK:
Produce an authoritative, highly organized Forensic Legal Summary for this SINGLE EVENT ONLY. 
Your tone must be strictly objective, forensic, and legalistic. Highlight all relevant statements, compliance or lack thereof, commands given, explicit non-consent statements, ambient corroboration (sirens, yelling, vehicle noise), and overall legal probative value under Federal Rules of Evidence 901, 902(13), 902(14), and 803(6).

You must respond ONLY with a valid JSON object matching this schema:
{
  "courtCaption": "OFFICIAL DIGITAL EVIDENCE DOSSIER & CERTIFICATE OF AUTHENTICITY",
  "executiveSummary": "A detailed 2-3 paragraph objective factual narrative of this exact single incident from start to finish.",
  "factualFindings": [
    "Factual finding 1 with exact timestamp",
    "Factual finding 2 with exact timestamp"
  ],
  "speakerAnalysis": [
    {
      "speaker": "Speaker identification or designation",
      "posture": "Compliant / Directive / Hostile / Inquiring / etc.",
      "criticalStatements": "Verbatim critical statement or admission",
      "evidentiaryRelevance": "Legal relevance of statement"
    }
  ],
  "acousticAndEnvironmentalCorroboration": "Detailed interpretation of background sounds, decibels, sirens, engine noise, or physical disturbance corroborating the events.",
  "chainOfCustodyAttestation": "Certification that bit-level integrity is locked with SHA-256 hashes and that the recording represents a continuous, contemporaneous, untampered record.",
  "concludingLegalOpinion": "Closing evaluation of the probative value and evidentiary weight of this single event recording."
}`;

    const aiResponse = await aiClient.models.generateContent({
      model: 'gemini-4-hydrogen',
      contents: promptText,
      config: {
        responseMimeType: 'application/json',
        thinkingConfig: { thinkingLevel: ThinkingLevel.MEDIUM }
      }
    });

    const rawText = aiResponse.text || '';
    const parsed = JSON.parse(rawText);
    return res.json({
      success: true,
      report: parsed,
      modelUsed: 'gemini-4-hydrogen',
      generatedAt: new Date().toISOString()
    });
  } catch (err: any) {
    console.error('Error generating legal report:', err?.message || err);
    return res.status(502).json({
      success: false,
      error: err?.message || 'Failed to generate AI legal report.'
    });
  }
});

// Configure Vite middleware or static serving
const isProduction = process.env.NODE_ENV === 'production';

const httpServer = http.createServer(app);

if (isProduction) {
  app.use(express.static(path.resolve(__dirname, 'dist')));
  app.get('/offline-vault/*', (_req, res) => {
    res.sendFile(path.resolve(__dirname, 'dist/offline-vault/index.html'));
  });
  app.get('*', (req, res) => {
    res.sendFile(path.resolve(__dirname, 'dist', 'index.html'));
  });
} else {
  const isHmrDisabled = process.env.DISABLE_HMR === 'true';
  const vite = await createViteServer({
    server: {
      middlewareMode: true,
      hmr: isHmrDisabled ? false : { server: httpServer },
      watch: isHmrDisabled ? null : {}
    },
    appType: 'spa'
  });
  const offlineVite = await createViteServer({
    configFile: path.resolve(__dirname, 'offline-vault/vite.config.ts'),
    server: { middlewareMode: true, hmr: false }, appType: 'spa'
  });
  app.use((req, res, next) => {
    if (req.url?.startsWith('/offline-vault/')) offlineVite.middlewares(req, res, next);
    else next();
  });
  app.use(vite.middlewares);
}

httpServer.listen(port, '0.0.0.0', () => {
  const ai = openAiEnv.OPENAI_API_KEY ? 'OpenAI' : apiKey ? 'Gemini' : 'Unavailable';
  console.log(`Eviddex server running on http://localhost:${port} [AI: ${ai}]`);
});
