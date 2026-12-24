import { expect, test } from 'vitest'
import type { Tag } from '../api/phase1'
import { makeProject } from '../test/fixtures'
import { applySuggestion, parseQuickAdd, suggestQuickAdd } from './quickAddSyntax'

function tag(id: string, name: string): Tag {
  return { id, name, color: '#3D3A8C', version: 0 }
}

const labels = {
  projects: [
    makeProject({ id: 'thesis', name: 'Yüksek lisans tezi' }),
    makeProject({ id: 'masters', name: 'Yüksek lisans' }),
    makeProject({ id: 'old', name: 'Eski iş', archived: true }),
  ],
  tags: [tag('code', 'Kod'), tag('writing', 'Yazım'), tag('admin', 'İdari')],
}

test('should_take_tag_and_project_out_of_the_title_when_they_exist', () => {
  expect(parseQuickAdd('Hocaya yaz @Yüksek lisans tezi #yazım bölüm 3', labels)).toMatchObject({
    title: 'Hocaya yaz bölüm 3',
    projectId: 'thesis',
    tagIds: ['writing'],
  })
})

test.each(['#İdari', '#idari', '#IDARI', '#ıdarı', '#I\u0307dari'])(
  'should_match_turkish_letters_when_typed_as_%s',
  (marker) => {
    expect(parseQuickAdd(`Form ${marker}`, labels)).toMatchObject({ title: 'Form', tagIds: ['admin'] })
  },
)

test('should_choose_the_longest_name_when_one_project_name_starts_another', () => {
  expect(parseQuickAdd('@yuksek lisans tezi oku', labels)).toMatchObject({ title: 'oku', projectId: 'thesis' })
  expect(parseQuickAdd('@yuksek lisans oku', labels)).toMatchObject({ title: 'oku', projectId: 'masters' })
})

test('should_prefer_the_same_letter_case_when_two_tags_differ_only_by_case', () => {
  const tags = [tag('lower', 'kod'), tag('upper', 'Kod')]
  expect(parseQuickAdd('x #Kod', { projects: [], tags }).tagIds).toEqual(['upper'])
})

test.each([
  'PR #42 için bak',
  'deniz@example.com adresine yaz',
  'C# ve #kodlama',
  'Taşı @Eski iş',
  'Tek # ve @ işareti',
])('should_leave_the_title_unchanged_when_nothing_matches_in_%s', (text) => {
  expect(parseQuickAdd(text, labels)).toEqual({ title: text, projectId: undefined, tagIds: [], markers: [] })
})

test('should_keep_the_second_project_in_the_title_when_two_are_written', () => {
  expect(parseQuickAdd('Karşılaştır @yüksek lisans @yüksek lisans tezi', labels)).toMatchObject({
    title: 'Karşılaştır @yüksek lisans tezi',
    projectId: 'masters',
  })
})

test('should_add_a_tag_once_when_it_is_repeated', () => {
  expect(parseQuickAdd('#kod düzelt #Kod', labels)).toMatchObject({ title: 'düzelt', tagIds: ['code'] })
})

test('should_suggest_by_word_start_when_the_caret_is_in_a_marker', () => {
  const text = 'Oku @lis'
  expect(suggestQuickAdd(text, text.length, labels)?.options.map((item) => item.id)).toEqual(['thesis', 'masters'])
  expect(suggestQuickAdd('Oku #', 5, labels)?.options).toHaveLength(3)
})

test('should_not_suggest_when_the_marker_is_complete_or_unknown', () => {
  expect(suggestQuickAdd('Oku #kod', 8, labels)).toBeNull()
  expect(suggestQuickAdd('Oku #yok', 8, labels)).toBeNull()
  expect(suggestQuickAdd('Oku', 3, labels)).toBeNull()
})

test('should_replace_the_whole_word_when_a_suggestion_is_chosen', () => {
  const suggestions = suggestQuickAdd('Oku #yaz bugün', 7, labels)
  expect(applySuggestion('Oku #yaz bugün', suggestions!, 'Yazım')).toEqual({
    text: 'Oku #Yazım bugün',
    caret: 11,
  })
})

test('should_keep_suggesting_a_longer_name_when_a_shorter_one_already_matches', () => {
  const suggest = (text: string) => suggestQuickAdd(text, text.length, labels)?.options.map((item) => item.id)
  expect(suggest('Oku @Yüksek lisans t')).toEqual(['thesis'])
  expect(suggest('Oku @Yüksek lisans ')).toBeUndefined()
  expect(suggest('Oku @Yüksek lisans bölüm')).toBeUndefined()
  expect(suggest('Oku @Yüksek lisans #kod @yük')).toBeUndefined()
})
