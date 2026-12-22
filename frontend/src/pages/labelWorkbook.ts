import type { Row } from 'write-excel-file/browser'
import type { LabelImage } from '../api/datasetLabels'
import type { DatasetVersionEntry } from '../api/datasetVersions'

const headers = [
  '이미지 이름', '라벨 입력', '라벨 속성 입력 (JSON)', '이미지 속성 입력 (JSON)',
  '현재 라벨', '현재 라벨 속성 (JSON)', '현재 이미지 속성 (JSON)', '이미지 ID', '영구 버전 ID',
]

export function parseAttributes(text: string): Record<string, unknown> | null {
  try {
    const value = JSON.parse(text)
    return value && typeof value === 'object' && !Array.isArray(value) ? value : null
  } catch {
    return null
  }
}

export async function downloadLabels(versionId: string, entries: DatasetVersionEntry[], images: Map<string, LabelImage>) {
  const { default: writeXlsxFile } = await import('write-excel-file/browser')
  const guide = [
    ['이미지 라벨 작성법', '초록색 제목의 B~D열만 입력하세요. 빈칸은 기존 값을 유지합니다. 업로드 후 라벨 버전을 저장하세요.'],
    ['B열  라벨', '불러온 라벨셋의 라벨명을 입력하면 E열의 라벨을 교체합니다. 목록 밖 라벨은 화면에서 개별 또는 일괄 해제하세요.'],
    ['C열  라벨 속성', '예시  {"심각도":"높음"}   B열의 라벨에 적용합니다. B열이 비어 있으면 E열의 라벨에 적용합니다.'],
    ['D열  이미지 속성', '예시  {"split":"train"}   이미지당 한 번만 입력하세요. C열과 D열은 각각 기존 속성 전체를 교체합니다.'],
    ['여러 라벨 추가', '빈 행에 같은 이미지의 A열과 H~I열을 복사하고 B열에 다른 라벨을 입력하세요. 속성이 필요하면 C열도 채우세요.'],
  ]
  const firstDataRow = guide.length + 3
  guide.push(['파일명 첫 글자가 라벨일 때',
    `예시  3-000.png → 3    B${firstDataRow}에 =LEFT(A${firstDataRow},1)을 넣고 아래로 채워 저장하세요. 수식 오류는 빈칸으로 처리됩니다.`])
  const rows: Row[] = guide.map(([title, text]) => [
    { value: title, height: 21, alignVertical: 'center', fontWeight: 'bold', backgroundColor: '#E2E8F0', color: '#1E293B' },
    { value: text, columnSpan: 5, alignVertical: 'center', backgroundColor: '#F8FAFC', color: '#1E293B' },
    null, null, null, null,
  ])
  rows.push(headers.map((value, index) => ({
    value, height: 22, alignVertical: 'center', fontWeight: 'bold', color: '#FFFFFF',
    backgroundColor: index >= 1 && index <= 3 ? '#047857' : '#334155',
  })))
  const headerRow = rows.length
  for (const entry of entries) {
    const image = images.get(entry.entryId)
    for (const label of image?.labels.length ? image.labels : [null]) {
      rows.push([
        entry.originalFilename, null, null, null,
        label?.name, label?.attributesJson, image?.attributesJson, entry.entryId, versionId,
      ])
    }
  }
  await writeXlsxFile(rows, {
    sheet: '이미지 라벨', stickyRowsCount: headerRow,
    autoFilter: { from: { row: headerRow, column: 1 }, to: { row: rows.length, column: headers.length } },
    columns: [36, 22, 32, 32, 22, 32, 32, 40, 40].map(width => ({ width })),
  }).toFile(`이미지-라벨-${versionId.slice(-8)}.xlsx`)
}

type ImageEdits = {
  attributesJson?: string
  replaced: Set<string>
  labels: Map<string, string | null>
}

export async function uploadLabels(file: File, versionId: string, entries: DatasetVersionEntry[],
  images: Map<string, LabelImage>, names: string[]) {
  const { readSheet } = await import('read-excel-file/browser')
  const rows = await readSheet(file, { trim: false }).catch(() => {
    throw new Error('엑셀을 읽을 수 없습니다. 다운로드한 .xlsx 양식을 사용해 주세요.')
  })
  const headerIndex = rows.findIndex(row => headers.every((header, index) => row[index] === header))
  if (headerIndex === -1) {
    throw new Error('엑셀 열 제목이 일치하지 않습니다. 다운로드한 양식을 사용해 주세요.')
  }
  const filenames = new Map(entries.map(entry => [entry.entryId, entry.originalFilename]))
  const edits = new Map<string, ImageEdits>()
  const definitions = new Set(names)
  for (let index = headerIndex + 1; index < rows.length; index++) {
    const [filename, input, labelValue, imageValue, previous, , , id, version] = rows[index]
    const name = String(input ?? '').trim()
    const labelJson = String(labelValue ?? '').trim()
    const imageJson = String(imageValue ?? '').trim()
    if (!name && !labelJson && !imageJson) continue
    const row = `엑셀 ${index + 1}행`
    if (version !== versionId || typeof id !== 'string' || typeof filename !== 'string' || filenames.get(id) !== filename) {
      throw new Error(`${row}의 이미지 이름이나 ID가 선택한 영구 버전과 일치하지 않습니다.`)
    }
    const edit: ImageEdits = edits.get(id) ?? { replaced: new Set(), labels: new Map() }
    if (imageJson) {
      if (!parseAttributes(imageJson)) throw new Error(`${row}의 이미지 속성은 JSON 객체로 입력해 주세요.`)
      if (edit.attributesJson && edit.attributesJson !== imageJson) {
        throw new Error(`${row}의 이미지 속성이 같은 이미지의 다른 행과 다릅니다.`)
      }
      edit.attributesJson = imageJson
    }
    if (name || labelJson) {
      const oldName = String(previous ?? '')
      const target = name || oldName
      if (!definitions.size) throw new Error('라벨셋을 먼저 불러온 뒤 엑셀을 업로드해 주세요.')
      if (oldName && !definitions.has(oldName)) {
        throw new Error(`${row}의 기존 라벨 ‘${oldName}’은 현재 라벨셋에 없습니다. 라벨 관리 화면에서 직접 해제해 주세요.`)
      }
      if (!target) throw new Error(`${row}에 속성을 적용할 라벨을 입력해 주세요.`)
      if (!definitions.has(target)) throw new Error(`${row}의 라벨 ‘${target}’이 현재 라벨셋에 없습니다.`)
      if (target.length > 200 || (name && typeof input !== 'string' && typeof input !== 'number')) {
        throw new Error(`${row}의 라벨은 200자 이내의 문자나 숫자로 입력해 주세요.`)
      }
      if (labelJson && !parseAttributes(labelJson)) throw new Error(`${row}의 라벨 속성은 JSON 객체로 입력해 주세요.`)
      if (edit.labels.has(target)) throw new Error(`${row}에 같은 이미지의 라벨 ‘${target}’이 중복되었습니다.`)
      const existing = images.get(id)?.labels.find(label => label.name === target)
      if (!name && !existing) throw new Error(`${row}의 현재 라벨이 화면과 다릅니다. 엑셀을 다시 다운로드해 주세요.`)
      if (oldName) edit.replaced.add(oldName)
      edit.labels.set(target, labelJson || existing?.attributesJson || null)
    }
    edits.set(id, edit)
  }
  if (!edits.size) throw new Error('B~D열에 적용할 라벨이나 속성을 입력해 주세요.')
  const updated = new Map(images)
  for (const [imageId, edit] of edits) {
    const image = images.get(imageId)
    const assignments = new Map(image?.labels.map(label => [label.name, label.attributesJson]))
    for (const name of edit.replaced) if (!edit.labels.has(name)) assignments.delete(name)
    for (const [name, attributesJson] of edit.labels) assignments.set(name, attributesJson)
    const labels = Array.from(assignments, ([name, attributesJson]) => ({ name, attributesJson }))
    updated.set(imageId, { imageId, labels, attributesJson: edit.attributesJson ?? image?.attributesJson ?? null })
  }
  return { images: updated, count: edits.size }
}
