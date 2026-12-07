import { FAULTS } from './copy';

/** D26: 바꾸면 곧바로 검사하고, 검사 중에는 바꿀 수 없다. */
export function FaultSwitch({ value, busy, onChange }: { value: string; busy: boolean; onChange: (next: string) => void }) {
  return (
    <fieldset disabled={busy}>
      <legend>켤 결함</legend>
      {FAULTS.map((it) => (
        <label className="seg" key={it.value}>
          <input type="radio" name="fault" value={it.value} checked={value === it.value} onChange={() => onChange(it.value)} />
          <span>{it.label}</span>
        </label>
      ))}
    </fieldset>
  );
}
