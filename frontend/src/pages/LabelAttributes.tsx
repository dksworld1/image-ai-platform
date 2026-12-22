import { useEffect, useRef, useState } from 'react'
import type { LabelAttribute } from '../api/datasetLabels'
import { VersionTable } from './DatasetVersionPanel'
import { parseAttributes } from './labelWorkbook'

export const labelAttributeTypes = { TEXT: '문자열', NUMBER: '숫자', SELECT: '단일 선택', BOOLEAN: '예 / 아니요' }

function AttributeInput({ field, label, value, onChange }: {
  field: LabelAttribute; label: string; value: string; onChange: (value: string) => void
}) {
  if (field.type === 'BOOLEAN' || field.type === 'SELECT') {
    return <select aria-label={label} value={value} onChange={event => onChange(event.target.value)}>
      <option value="">미지정</option>
      {field.type === 'BOOLEAN' ? <><option value="true">예</option><option value="false">아니요</option></>
        : field.options.filter(Boolean).map((item, index) => <option key={index} value={item}>{item}</option>)}
    </select>
  }
  return <input aria-label={label} type={field.type === 'NUMBER' ? 'number' : 'text'} step="any"
    value={value} onChange={event => onChange(event.target.value)} />
}

function attributeValue(field: LabelAttribute, text: string) {
  if (field.type === 'NUMBER') return Number(text)
  if (field.type === 'BOOLEAN') return text === 'true'
  return text
}

export function checkedAttributes(fields: LabelAttribute[], text: string | null) {
  const parsed = text === null ? {} : parseAttributes(text)
  if (!parsed) throw new Error('속성을 JSON 객체로 입력해 주세요.')
  const values = new Map(Object.entries(parsed))
  let changed = false
  for (const field of fields) {
    const key = field.name
    if (!values.has(key) && field.defaultValue != null) {
      values.set(key, attributeValue(field, field.defaultValue))
      changed = true
    }
    const value = values.get(key)
    if (value == null || (typeof value === 'string' && !value.trim())) {
      if (field.required) throw new Error(`‘${key}’ 속성을 입력해 주세요.`)
    } else if (field.type === 'SELECT' ? typeof value !== 'string' || !field.options.includes(value)
      : field.type === 'NUMBER' ? !Number.isFinite(value)
      : typeof value !== (field.type === 'BOOLEAN' ? 'boolean' : 'string')) {
      throw new Error(`‘${key}’ 속성은 ${labelAttributeTypes[field.type]} 형식으로 입력해 주세요.`)
    }
  }
  return changed ? JSON.stringify(Object.fromEntries(values)) : text
}

export function LabelValues({ fields, text, onChange }: {
  fields: LabelAttribute[]; text: string; onChange: (value: string) => void
}) {
  if (!fields.length) return null
  const values = text ? parseAttributes(text) : {}
  if (!values) return <span>아래 JSON 형식을 확인해 주세요.</span>
  return fields.map(field => <label key={field.name}>{field.name}{field.required && ' (필수)'}
    <AttributeInput field={field} label={field.name}
      value={String((Object.hasOwn(values, field.name) ? values[field.name] : field.defaultValue) ?? '')}
      onChange={value => onChange(JSON.stringify({ ...values, [field.name]: value ? attributeValue(field, value) : null }))} />
  </label>)
}

export function LabelAttributesDialog({ name, attributes, onApply, onClose }: {
  name: string; attributes: LabelAttribute[]; onApply: (fields: LabelAttribute[]) => void; onClose: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [fields, setFields] = useState(attributes)
  const [error, setError] = useState('')
  useEffect(() => { dialog.current?.showModal() }, [])

  function change(index: number, patch: Partial<LabelAttribute>) {
    setFields(fields.map((field, i) => i === index ? { ...field, ...patch } : field))
  }

  function apply() {
    const names = new Set<string>()
    const result: LabelAttribute[] = []
    for (const field of fields) {
      const key = field.name.trim()
      if (!key || names.has(key)) return setError('속성명을 입력하고 중복된 이름을 확인해 주세요.')
      names.add(key)
      const options = field.options.map(item => item.trim()).filter(Boolean)
      if (field.type === 'SELECT' && (!options.length || new Set(options).size !== options.length)) {
        return setError(`‘${key}’의 선택지를 중복 없이 입력해 주세요.`)
      }
      let defaultValue = field.defaultValue?.trim() || null
      if (defaultValue && field.type === 'NUMBER') defaultValue = String(Number(defaultValue))
      result.push({ ...field, name: key, options, defaultValue })
    }
    onApply(result)
  }

  return <dialog ref={dialog} className="dataset-detail-modal label-set-dialog" aria-labelledby="label-fields-title"
    onClose={event => { event.stopPropagation(); onClose() }}>
    <div className="dataset-detail-heading">
      <h2 id="label-fields-title">{name} · 라벨 속성 정의</h2>
      <button type="button" className="secondary-action" onClick={() => {
        setFields([...fields, { name: '', type: 'TEXT', defaultValue: null, options: [], required: false }])
        requestAnimationFrame(() => dialog.current?.querySelector<HTMLInputElement>('tbody tr:last-child input')?.focus())
      }}>속성 추가</button>
    </div>
    {error && <p role="alert">{error}</p>}
    <form className="dataset-form" onSubmit={event => { event.preventDefault(); apply() }}>
      <VersionTable labels={['속성명', '타입', '선택지', '기본값', '필수', '삭제']} caption={`속성 ${fields.length}개`}
        initialWidths={[20, 17, 26, 18, 9, 10]}>
        {!fields.length && <tr><td colSpan={6}>속성 추가를 눌러 입력 항목을 정의하세요.</td></tr>}
        {fields.map((field, i) => <tr key={i}>
          <td><input required aria-label={`속성명 ${i + 1}`} value={field.name} maxLength={200}
            onChange={event => change(i, { name: event.target.value })} /></td>
          <td><select aria-label={`타입 ${i + 1}`} value={field.type} onChange={event => change(i, {
            type: event.target.value as LabelAttribute['type'], options: [], defaultValue: null,
          })}>{Object.entries(labelAttributeTypes).map(([value, text]) => <option key={value} value={value}>{text}</option>)}</select></td>
          <td>{field.type === 'SELECT' ? <input aria-label={`선택지 ${i + 1}`} required placeholder="쉼표로 구분"
            value={field.options.join(',')} onChange={event => {
              const options = event.target.value.split(',')
              change(i, { options, defaultValue: options.includes(field.defaultValue ?? '') ? field.defaultValue : null })
            }} /> : '—'}</td>
          <td><AttributeInput field={field} label={`기본값 ${i + 1}`} value={field.defaultValue ?? ''}
            onChange={defaultValue => change(i, { defaultValue })} /></td>
          <td><input type="checkbox" aria-label={`필수 ${i + 1}`} checked={field.required}
            onChange={event => change(i, { required: event.target.checked })} /></td>
          <td><button type="button" className="secondary-action" aria-label={`속성 ${i + 1} 제거`}
            onClick={() => setFields(fields.filter((_, index) => index !== i))}>제거</button></td>
        </tr>)}
      </VersionTable>
      <div className="label-inline">
        <button type="button" className="secondary-action" onClick={onClose}>취소</button>
        <button className="primary-action">속성 적용</button>
      </div>
    </form>
  </dialog>
}
