import { useEffect, useId, useState, type ReactNode } from 'react';

export type Tone = 'neutral' | 'ok' | 'warn' | 'alarm';

const SYMBOL: Record<Tone, string> = { neutral: '○', ok: '●', warn: '▲', alarm: '■' };

export function Panel(props: { title: string; aside?: ReactNode; children: ReactNode }) {
  const id = useId();
  return (
    <section className="panel" aria-labelledby={id}>
      <header className="panel-head">
        <h2 id={id}>{props.title}</h2>
        {props.aside}
      </header>
      <div className="panel-body">{props.children}</div>
    </section>
  );
}

export function Status(props: { tone: Tone; children: ReactNode }) {
  return (
    <span className={`status status-${props.tone}`}>
      <span aria-hidden="true">{SYMBOL[props.tone]}</span>
      {props.children}
    </span>
  );
}

export function Notice(props: {
  tone: Tone;
  children: ReactNode;
  onDismiss?: (() => void) | undefined;
}) {
  return (
    <div className={`notice notice-${props.tone}`} role={props.tone === 'alarm' ? 'alert' : 'status'}>
      <div>
        <span aria-hidden="true">{SYMBOL[props.tone]} </span>
        {props.children}
      </div>
      {props.onDismiss && (
        <button type="button" className="btn" onClick={props.onDismiss}>
          Cerrar
        </button>
      )}
    </div>
  );
}

export function CopyButton(props: { text: string; label: string }) {
  const [result, setResult] = useState<'idle' | 'copied' | 'failed'>('idle');
  const copy = () => {
    // The clipboard only exists on secure origins (HTTPS, localhost).
    const clipboard = navigator.clipboard as Clipboard | undefined;
    const written = clipboard ? clipboard.writeText(props.text) : Promise.reject(new Error());
    written.then(
      () => setResult('copied'),
      () => setResult('failed'),
    );
  };
  return (
    <button type="button" className="btn" onClick={copy} aria-label={props.label}>
      <span aria-live="polite">
        {result === 'idle' ? 'Copiar' : result === 'copied' ? 'Copiado' : 'No se pudo copiar'}
      </span>
    </button>
  );
}

export type Theme = 'auto' | 'light' | 'dark';

const THEMES: { id: Theme; label: string }[] = [
  { id: 'auto', label: 'Auto' },
  { id: 'light', label: 'Claro' },
  { id: 'dark', label: 'Oscuro' },
];

function storedTheme(): Theme {
  try {
    const value = localStorage.getItem('theme');
    return value === 'light' || value === 'dark' ? value : 'auto';
  } catch {
    return 'auto';
  }
}

export function ThemeSwitch() {
  const [theme, setTheme] = useState<Theme>(storedTheme);
  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    try {
      localStorage.setItem('theme', theme);
    } catch {
      // Private mode: the choice just does not survive a reload.
    }
  }, [theme]);
  return (
    <div className="row" role="group" aria-label="Tema de color">
      {THEMES.map((t) => (
        <button
          key={t.id}
          type="button"
          className="btn"
          aria-pressed={theme === t.id}
          onClick={() => setTheme(t.id)}
        >
          {t.label}
        </button>
      ))}
    </div>
  );
}
