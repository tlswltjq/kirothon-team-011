package dev.kirothon.resume.resume;

import dev.kirothon.resume.pdf.PdfTypes.RegionType;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** 가린 위치의 종류를 이름 문자열로 저장한다. */
@Converter
public class RegionTypeConverter implements AttributeConverter<RegionType, String> {
    @Override
    public String convertToDatabaseColumn(RegionType type) {
        return type == null ? null : type.name();
    }

    @Override
    public RegionType convertToEntityAttribute(String name) {
        return name == null ? null : RegionType.valueOf(name);
    }
}
