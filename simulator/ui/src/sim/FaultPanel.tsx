import { useState, type SubmitEvent } from 'react';
import { Notice, Panel } from '../design/ui';
import { request } from '../lib/api';
import {
  buildRequest,
  describeFault,
  FAULTS,
  faultSpec,
  initialValues,
  remainingMs,
  visibleParams,
  type FaultSpec,
} from './faultForm';
import { formatDuration } from './format';
import { targetLabel } from './tags';
import type { Fault, FaultType, SimState } from './types';
import { useAction } from './useAction';

export function FaultPanel({ state, connected }: { state: SimState; connected: boolean }) {
  const [open, setOpen] = useState<FaultType | null>(null);
  const action = useAction();
  const disabled = !connected || action.busy;
  const remove = (fault: Fault) =>
    void action.run(() => request('DELETE', `/api/faults/${encodeURIComponent(fault.id)}`));

  return (
    <Panel
      title="Inyección de fallos"
      aside={
        state.faults.length > 0 && (
          <button
            type="button"
            className="btn"
            disabled={disabled}
            onClick={() => void action.run(() => request('DELETE', '/api/faults'))}
          >
            Quitar todos
          </button>
        )
      }
    >
      <div className="stack">
        {action.error && (
          <Notice tone="alarm" onDismiss={action.dismiss}>
            {action.error}
          </Notice>
        )}

        <h3>Activos</h3>
        {state.faults.length === 0 ? (
          <p className="muted">Ninguno: los clientes ven los valores reales.</p>
        ) : (
          <ul className="list" data-testid="active-faults">
            {state.faults.map((fault) => {
              const left = remainingMs(fault, state.timestamp);
              const name = faultSpec(fault.type).name;
              return (
                <li key={fault.id} className="active-fault">
                  <div>
                    <strong>
                      <span aria-hidden="true">▲ </span>
                      {name}
                    </strong>
                    <div className="small">{describeFault(fault)}</div>
                    <div className="small muted">
                      {left === null ? 'Sin caducidad' : `Quedan ${formatDuration(left)}`}
                    </div>
                  </div>
                  <button
                    type="button"
                    className="btn"
                    disabled={disabled}
                    aria-label={`Quitar ${name} en ${targetLabel(fault.target)}`}
                    onClick={() => remove(fault)}
                  >
                    Quitar
                  </button>
                </li>
              );
            })}
          </ul>
        )}

        <h3>Inyectar</h3>
        <ul className="list">
          {FAULTS.map((spec) => (
            <li key={spec.type}>
              <button
                type="button"
                className="fault-type"
                aria-expanded={open === spec.type}
                onClick={() => setOpen(open === spec.type ? null : spec.type)}
              >
                <span aria-hidden="true">{open === spec.type ? '−' : '+'}</span>
                <span>
                  <strong>{spec.name}</strong>
                  <span className="small muted">{spec.description}</span>
                </span>
              </button>
              {open === spec.type && (
                <FaultForm
                  spec={spec}
                  disabled={disabled}
                  replay={state.mode === 'REPLAY'}
                  submit={(body) => action.run(() => request('POST', '/api/faults', body))}
                />
              )}
            </li>
          ))}
        </ul>
      </div>
    </Panel>
  );
}

function FaultForm(props: {
  spec: FaultSpec;
  disabled: boolean;
  replay: boolean;
  submit: (body: unknown) => Promise<boolean>;
}) {
  const { spec } = props;
  const [values, setValues] = useState(() => initialValues(spec));
  const [errors, setErrors] = useState<Record<string, string>>({});

  const onSubmit = (event: SubmitEvent) => {
    event.preventDefault();
    const result = buildRequest(spec.type, values);
    setErrors(result.ok ? {} : result.errors);
    if (result.ok) void props.submit(result.request);
  };

  const input = (name: string, label: string, hint: string, value: string, change: (v: string) => void) => {
    const id = `${spec.type}-${name}`;
    const error = errors[name];
    return (
      <div className="field" key={name}>
        <label htmlFor={id}>{label}</label>
        <input
          id={id}
          inputMode="decimal"
          autoComplete="off"
          value={value}
          aria-invalid={error !== undefined}
          aria-describedby={`${id}-hint`}
          onChange={(e) => change(e.target.value)}
        />
        <span id={`${id}-hint`} className={error ? 'small field-error' : 'small muted'}>
          {error ?? hint}
        </span>
      </div>
    );
  };

  return (
    <form className="stack fault-form" onSubmit={onSubmit} noValidate aria-label={spec.name}>
      <div className="field">
        <label htmlFor={`${spec.type}-target`}>Objetivo</label>
        <select
          id={`${spec.type}-target`}
          value={values.target}
          onChange={(e) => setValues({ ...values, target: e.target.value })}
        >
          {spec.targets.map((target) => (
            <option key={target} value={target}>
              {targetLabel(target)}
            </option>
          ))}
        </select>
      </div>
      {visibleParams(spec, values.target).map((param) =>
        input(param.name, param.label, param.hint, values.params[param.name] ?? '', (v) =>
          setValues({ ...values, params: { ...values.params, [param.name]: v } }),
        ),
      )}
      {input('duration', 'Duración (s)', 'Vacío: hasta que lo quites.', values.duration, (v) =>
        setValues({ ...values, duration: v }),
      )}
      {props.replay && spec.type === 'PUMP_TRIP' && (
        <p className="small">Durante una reproducción el disparo no tiene efecto visible.</p>
      )}
      <button type="submit" className="btn btn-primary" disabled={props.disabled}>
        Inyectar fallo
      </button>
    </form>
  );
}
