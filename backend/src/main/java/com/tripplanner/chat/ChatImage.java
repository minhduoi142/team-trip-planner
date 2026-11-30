package com.tripplanner.chat;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Một ảnh đính kèm trong tin nhắn (bảng trip_message_images). Object ở bucket riêng tư, không có URL công khai. */
@Embeddable
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class ChatImage {

    @Column(name = "file_key", length = 200, nullable = false)
    private String fileKey;

    @Column(name = "file_type", length = 50, nullable = false)
    private String fileType;

    @Column(name = "width")
    private Integer width;

    @Column(name = "height")
    private Integer height;
}
