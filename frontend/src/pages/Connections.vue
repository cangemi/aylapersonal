<script setup>
import Icon from '../components/Icon.vue'
import Whatsapp from './Whatsapp.vue'
</script>

<template>
  <div class="page-heading">
    <div>
      <h1>Conexões</h1>
      <p>Conecte seu WhatsApp à Ayla.</p>
    </div>
    <span class="stat-icon lavender"><Icon name="globe" :size="24" /></span>
  </div>
  <Whatsapp embedded />
</template>
