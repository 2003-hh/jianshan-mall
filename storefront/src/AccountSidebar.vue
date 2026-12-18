<template>
  <nav class="panel filter" aria-label="我的账户">
    <h3>我的账户</h3>
    <RouterLink to="/account">个人中心</RouterLink>
    <RouterLink to="/orders">我的订单</RouterLink>
    <RouterLink to="/after-sales">我的售后</RouterLink>
    <RouterLink to="/subscriptions">我的预约</RouterLink>
    <RouterLink to="/notifications">站内消息</RouterLink>
    <RouterLink to="/addresses">收货地址</RouterLink>
    <RouterLink :to="{ name: 'order-support' }">联系人工客服</RouterLink>
  </nav>
</template>
