<script setup>
defineProps({
  name: { type: String, required: true },
  size: { type: [Number, String], default: 16 },
})
</script>

<template>
  <svg
    class="app-icon"
    :width="size"
    :height="size"
    viewBox="0 0 16 16"
    fill="none"
    stroke="currentColor"
    stroke-width="1.45"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
    focusable="false"
  >
    <template v-if="name === 'chat'">
      <path d="M13.4 9.3a2 2 0 0 1-2 2H6.2L3 13.4V4.5a2 2 0 0 1 2-2h6.4a2 2 0 0 1 2 2z" />
    </template>
    <template v-else-if="name === 'quiz'">
      <circle cx="8" cy="8" r="5.8" />
      <path d="M6.3 6.2a1.8 1.8 0 0 1 3.4.6c0 1.3-1.7 1.4-1.7 2.6" />
      <path d="M8 12.1h.01" />
    </template>
    <template v-else-if="name === 'analysis'">
      <path d="M2.4 13.4h11.2" />
      <path d="M4.4 11V8.2" />
      <path d="M8 11V4" />
      <path d="M11.6 11V6.4" />
    </template>
    <template v-else-if="name === 'upload'">
      <path d="M8 10.6V2.8" />
      <path d="M5.2 5.4 8 2.6l2.8 2.8" />
      <path d="M2.8 10.2v2a1.6 1.6 0 0 0 1.6 1.6h7.2a1.6 1.6 0 0 0 1.6-1.6v-2" />
    </template>
    <template v-else-if="name === 'book'">
      <path d="M2.8 3.2h4.4a2.8 2.8 0 0 1 2.8 2.8v7.2a2.2 2.2 0 0 0-2.2-2.2H2.8z" />
      <path d="M13.2 3.2H8.8A2.8 2.8 0 0 0 6 6v7.2a2.2 2.2 0 0 1 2.2-2.2h5z" />
    </template>
    <template v-else-if="name === 'usage'">
      <path d="M2.7 12a5.3 5.3 0 1 1 10.6 0" />
      <path d="m8 9.9 2.7-3.3" />
      <circle cx="8" cy="9.9" r="1" />
    </template>
    <template v-else-if="name === 'eval'">
      <rect x="3" y="2.8" width="10" height="11" rx="1.6" />
      <path d="M6 2.8V2h4v.8" />
      <path d="m5.8 8.8 1.4 1.4 3-3.2" />
    </template>
    <template v-else-if="name === 'settings'">
      <path d="M2.8 4.5h10.4" />
      <circle cx="6" cy="4.5" r="1.3" />
      <path d="M2.8 11.5h10.4" />
      <circle cx="10" cy="11.5" r="1.3" />
    </template>
    <template v-else-if="name === 'users'">
      <circle cx="6" cy="5.5" r="2.2" />
      <path d="M2.5 13.2a3.5 3.5 0 0 1 7 0" />
      <path d="M10.4 3.6a2 2 0 0 1 0 3.8" />
      <path d="M11.4 9.4a3 3 0 0 1 2.1 2.8" />
    </template>
    <template v-else-if="name === 'logout'">
      <path d="M6.2 13.2H3.8a1.4 1.4 0 0 1-1.4-1.4V4.2a1.4 1.4 0 0 1 1.4-1.4h2.4" />
      <path d="M10 5.2 12.8 8 10 10.8" />
      <path d="M6.5 8h6.3" />
    </template>
    <template v-else-if="name === 'plus'">
      <path d="M8 3.2v9.6" />
      <path d="M3.2 8h9.6" />
    </template>
    <template v-else-if="name === 'file'">
      <path d="M4 2.8h5l3 3v7.4A1.8 1.8 0 0 1 10.2 15H4a1.8 1.8 0 0 1-1.8-1.8V4.6A1.8 1.8 0 0 1 4 2.8Z" />
      <path d="M9 2.8v3h3" />
    </template>
    <template v-else-if="name === 'refresh'">
      <path d="M13 8a5 5 0 1 1-1.6-3.7" />
      <path d="M13 2.8v3.4h-3.4" />
    </template>
    <template v-else-if="name === 'moon'">
      <path d="M13.2 9.4A5.4 5.4 0 0 1 6.6 2.8a5.4 5.4 0 1 0 6.6 6.6Z" />
    </template>
    <template v-else-if="name === 'sun'">
      <circle cx="8" cy="8" r="2.6" />
      <path d="M8 1.8v1.2M8 13v1.2M1.8 8h1.2M13 8h1.2M3.6 3.6l.9.9M11.5 11.5l.9.9M12.4 3.6l-.9.9M4.5 11.5l-.9.9" />
    </template>
    <template v-else-if="name === 'panel-left'">
      <rect x="2.2" y="3" width="11.6" height="10" rx="2" />
      <path d="M6.2 3v10" />
    </template>
    <template v-else-if="name === 'menu'">
      <path d="M3 5h10M3 8h10M3 11h10" />
    </template>
    <template v-else-if="name === 'close'">
      <path d="m4 4 8 8M12 4l-8 8" />
    </template>
    <template v-else-if="name === 'more'">
      <circle cx="3.4" cy="8" r=".9" fill="currentColor" stroke="none" />
      <circle cx="8" cy="8" r=".9" fill="currentColor" stroke="none" />
      <circle cx="12.6" cy="8" r=".9" fill="currentColor" stroke="none" />
    </template>
    <template v-else-if="name === 'check'">
      <path d="m3.4 8.4 3 3 6.2-6.8" />
    </template>
    <template v-else-if="name === 'loop'">
      <path d="M12.8 6.4A5 5 0 0 0 4.3 4.9" />
      <path d="M3.2 2.6v3.2h3.2" />
      <path d="M3.2 9.6a5 5 0 0 0 8.5 1.5" />
      <path d="M12.8 13.4v-3.2h-3.2" />
    </template>
  </svg>
</template>
