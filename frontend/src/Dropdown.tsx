import { useEffect, useId, useRef, useState } from 'react';
import type { KeyboardEvent } from 'react';
import { Check, ChevronDown } from 'lucide-react';

type Option = { value: string; label: string };

export function Dropdown({ label, name, value, options, onChange, placeholder = 'Choose an option' }: {
  label: string;
  name?: string;
  value: string;
  options: Option[];
  onChange: (value: string) => void;
  placeholder?: string;
}) {
  const id = useId();
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const root = useRef<HTMLDivElement>(null);
  const selected = options.findIndex(option => option.value === value);

  useEffect(() => {
    if (!open) return;
    const dismiss = (event: PointerEvent) => {
      if (event.target instanceof Node && !root.current?.contains(event.target)) setOpen(false);
    };
    window.addEventListener('pointerdown', dismiss);
    return () => window.removeEventListener('pointerdown', dismiss);
  }, [open]);

  useEffect(() => {
    if (open) document.getElementById(`${id}-option-${active}`)?.scrollIntoView({ block: 'nearest' });
  }, [open, active, id]);

  function choose(index: number) {
    const option = options[index];
    if (option) onChange(option.value);
    setOpen(false);
  }

  function handleKey(event: KeyboardEvent<HTMLButtonElement>) {
    const { key } = event;
    if (key === 'Tab') {
      setOpen(false);
      return;
    }
    if (key === 'Escape' && open) {
      event.preventDefault();
      event.stopPropagation();
      setOpen(false);
      return;
    }
    if (!['ArrowDown', 'ArrowUp', 'Home', 'End', 'Enter', ' '].includes(key)) return;
    event.preventDefault();
    if (!open) {
      setActive(key === 'End' || (key === 'ArrowUp' && selected < 0) ? options.length - 1 : Math.max(selected, 0));
      setOpen(true);
    } else if (key === 'Enter' || key === ' ') {
      choose(active);
    } else {
      const index = key === 'Home' ? 0 : key === 'End' ? options.length - 1 : active + (key === 'ArrowDown' ? 1 : -1);
      setActive(Math.min(options.length - 1, Math.max(index, 0)));
    }
  }

  return <div className="dropdown" ref={root}>
    <span id={`${id}-label`}>{label}</span>
    {name && <input type="hidden" name={name} value={value} />}
    <button type="button" className="dropdown-trigger" id={`${id}-trigger`} role="combobox"
      aria-labelledby={`${id}-label`} aria-controls={`${id}-list`} aria-expanded={open}
      aria-activedescendant={open ? `${id}-option-${active}` : undefined} disabled={!options.length}
      onKeyDown={handleKey} onBlur={() => setOpen(false)}
      onClick={() => { setActive(Math.max(selected, 0)); setOpen(!open); }}>
      {options[selected]?.label ?? placeholder}<ChevronDown size={16} />
    </button>
    <ul id={`${id}-list`} role="listbox" aria-labelledby={`${id}-label`} hidden={!open}>
      {options.map((option, index) => <li key={option.value} id={`${id}-option-${index}`}
        role="option" aria-selected={option.value === value} data-active={index === active}
        onMouseDown={event => event.preventDefault()} onMouseEnter={() => setActive(index)} onClick={() => choose(index)}>
        {option.label}{option.value === value && <Check size={15} />}
      </li>)}
    </ul>
  </div>;
}
