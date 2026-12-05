package com.ims.notification;

import java.util.List;

import com.ims.notification.NotificationService.Delivery;

/**
 * Internal event published (inside the transaction that saved the rows) once notifications are persisted. The
 * real-time module listens for it with AFTER_COMMIT and pushes each {@link Delivery} to its user.
 */
public record NotificationsCreated(List<Delivery> deliveries) {
}
