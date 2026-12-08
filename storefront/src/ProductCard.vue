<script setup>
defineProps({
  product: { type: Object, required: true },
  detailArrow: Boolean,
})
</script>

<template>
  <RouterLink class="product-card" :to="'/products/' + product.id">
    <span class="product-photo">
      <span class="product-photo-crop">
        <img
          :src="product.image"
          alt=""
          :class="{ 'speaker-photo': product.image?.endsWith('/portable-bluetooth-speaker.png') }"
        >
      </span>
    </span>
    <h3 :title="product.name">
      {{ product.name }}<span v-if="detailArrow" class="detail-arrow" aria-hidden="true">→</span>
    </h3>
    <strong>¥{{ product.price.toLocaleString() }}</strong> <small v-if="product.purchasable === false">售罄</small>
  </RouterLink>
</template>

<style scoped>
.product-card {
  display: block;
  min-width: 0;
}

.product-photo {
  display: grid;
  aspect-ratio: 4 / 3;
  padding: clamp(6px, .7vw, 10px);
  background: var(--white);
}

.product-photo-crop {
  display: block;
  min-height: 0;
  min-width: 0;
  overflow: hidden;
}

.product-photo img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.speaker-photo {
  scale: 1.14;
  transform-origin: 50% 72%;
}

h3 {
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow-wrap: anywhere;
  margin: 7px 0 2px;
  font-size: 16px;
  font-weight: 500;
  line-height: 1.4;
}

strong {
  display: block;
  font-size: 19px;
  font-weight: 700;
  line-height: 1.35;
}

@media (hover: hover) and (prefers-reduced-motion: no-preference) {
  .product-card { transition: transform 180ms ease; }
  .product-photo img { transition: transform 180ms ease; }
  .product-card:hover { transform: translateY(-2px); }
  .product-card:hover img { transform: scale(1.02); }
}

@media (max-width: 1100px) {
  h3 {
    height: 2.8em;
    font-size: 15px;
  }
}
</style>
