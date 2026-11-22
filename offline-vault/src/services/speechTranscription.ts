import { TranscriptEntry } from '../types/evidence';

export class SpeechTranscriptionService {
  private recognition: any = null;
  private isListening = false;
  private onTranscriptCallback: ((entry: TranscriptEntry) => void) | null = null;
  private language: string = 'en-US';
  private finishStop: (()=>void)|null=null;

  constructor() {
    const SpeechRecognition =
      (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition;

    if (SpeechRecognition) {
      this.recognition = new SpeechRecognition();
      this.recognition.continuous = true;
      this.recognition.interimResults = false;
      this.recognition.lang = this.language;

      this.recognition.onresult = (event: any) => {
        const lastResultIndex = event.results.length - 1;
        const result = event.results[lastResultIndex];
        if (result && result.isFinal) {
          const text = result[0].transcript.trim();
          const confidence = result[0].confidence || 0.95;
          if (text && this.onTranscriptCallback) {
            this.onTranscriptCallback({
              id: 'tx-' + Date.now() + '-' + Math.random().toString(36).substring(2, 6),
              timestamp: Date.now(),
              speaker: 'Speaker',
              text,
              confidence,
              language: this.language
            });
          }
        }
      };

      this.recognition.onerror = (err: any) => {
        console.warn('Speech recognition warning:', err);
      };

      this.recognition.onend = () => {
        if(!this.isListening){this.finishStop?.();return;}
        if (this.isListening) {
          try {
            this.recognition.start();
          } catch {
            // Ignored
          }
        }
      };
    }
  }

  setLanguage(lang: 'en' | 'es') {
    this.language = lang === 'es' ? 'es-ES' : 'en-US';
    if (this.recognition) {
      this.recognition.lang = this.language;
    }
  }

  startListening(callback: (entry: TranscriptEntry) => void) {
    this.onTranscriptCallback = callback;
    this.isListening = true;
    if (this.recognition) {
      try {
        this.recognition.start();
      } catch (e) {
        console.warn('Recognition start caught:', e);
      }
    }
  }

  async stopListening():Promise<void> {
    this.isListening = false;
    await new Promise<void>(resolve=>{
      const done=()=>{clearTimeout(timeout);this.onTranscriptCallback=null;this.finishStop=null;resolve();};
      const timeout=setTimeout(done,1000);this.finishStop=done;
      if(!this.recognition){done();return;}try{this.recognition.stop();}catch{done();}
    });
  }
}

export const audioTranscriptionService = new SpeechTranscriptionService();
