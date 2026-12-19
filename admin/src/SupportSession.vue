<script setup>
import { ref } from 'vue'
import { useSupportEvents } from './supportSync.js'

// 连接随登录会话存在，工作台打开时才读取接待数据。
const revision = ref(0)
const connection = useSupportEvents('/api/admin/support/ws', () => { revision.value++ })
</script>

<template>
  <slot :connection="connection" :revision="revision" />
</template>
