<script setup lang="ts">
/**
 * 日期 / 日期时间统一输入：包装 @vuepic/vue-datepicker，替换浏览器原生日历。
 * 对外仍保持原表单字符串格式：日期时间 `YYYY-MM-DDTHH:mm`，日期 `YYYY-MM-DD`。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { VueDatePicker } from '@vuepic/vue-datepicker'
import '@vuepic/vue-datepicker/dist/main.css'
import { zhCN } from 'date-fns/locale'
import { currentTheme } from '@/theme'

const props = withDefaults(defineProps<{
  modelValue: string
  withTime?: boolean
  placeholder?: string
}>(), {
  withTime: true,
  placeholder: '',
})

const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

const value = ref<string | null>(props.modelValue || null)
const isDark = ref(currentTheme() === 'dark')
let observer: MutationObserver | undefined

watch(
  () => props.modelValue,
  (next) => {
    const normalized = next || null
    if (normalized !== value.value) {
      value.value = normalized
    }
  },
)

watch(value, (next) => {
  const output = next ?? ''
  if (output !== props.modelValue) {
    emit('update:modelValue', output)
  }
})

const modelType = computed(() => (props.withTime ? "yyyy-MM-dd'T'HH:mm" : 'yyyy-MM-dd'))
const formats = computed(() => ({
  input: props.withTime ? 'yyyy-MM-dd HH:mm' : 'yyyy-MM-dd',
  preview: props.withTime ? 'yyyy-MM-dd HH:mm' : 'yyyy-MM-dd',
}))
const actionRow = computed(() => ({
  selectBtnLabel: '确定',
  cancelBtnLabel: '取消',
  nowBtnLabel: props.withTime ? '此刻' : '今天',
  showNow: true,
}))
const timeConfig = computed(() => ({
  is24: true,
  enableSeconds: false,
  minutesIncrement: 1,
}))

onMounted(() => {
  observer = new MutationObserver(() => {
    isDark.value = currentTheme() === 'dark'
  })
  observer.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] })
})

onBeforeUnmount(() => {
  observer?.disconnect()
})
</script>

<template>
  <div class="date-field">
    <VueDatePicker
      v-model="value"
      :model-type="modelType"
      :formats="formats"
      :enable-time-picker="withTime"
      :time-config="timeConfig"
      :action-row="actionRow"
      :locale="zhCN"
      :dark="isDark"
      :clearable="true"
      :teleport="true"
      :week-start="1"
      :placeholder="placeholder || (withTime ? '选择日期时间' : '选择日期')"
    />
  </div>
</template>

<style scoped>
.date-field {
  width: 100%;
}

.date-field :deep(.dp--main) {
  width: 100%;
}

.date-field :deep(.dp--input-wrap) {
  width: 100%;
}

.date-field :deep(.dp--input) {
  height: 36px;
  padding: 0 var(--space-3);
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-btn);
  background: var(--surface);
  color: var(--text);
  font-family: var(--font-sans);
  font-size: var(--fs-sm);
}

.date-field :deep(.dp--input-focus) {
  border-color: var(--primary);
  outline: none;
}

.date-field :deep(.dp--input-icon) {
  color: var(--text-3);
}
</style>
