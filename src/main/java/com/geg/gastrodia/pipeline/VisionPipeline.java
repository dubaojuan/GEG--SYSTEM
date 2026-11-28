package com.geg.gastrodia.pipeline;

import com.geg.gastrodia.config.AppProperties;
import com.geg.gastrodia.model.FeatureResult;
import com.geg.gastrodia.util.ImageStorage;
import org.springframework.stereotype.Service;

import java.nio.file.Path;

/**
 * 视觉分级流水线：把预处理 → 分割 → 特征量化顺序串起，任一环节失败即中断。
 * 单张样品照片完整经过流水线，质量检查不通过即中断判定。
 */
@Service
public class VisionPipeline {

    private final Preprocessor preprocessor;
    private final Segmentor segmentor;
    private final FeatureQuantifier quantifier;
    private final AppProperties props;

    public VisionPipeline(Preprocessor preprocessor, Segmentor segmentor,
                          FeatureQuantifier quantifier, AppProperties props) {
        this.preprocessor = preprocessor;
        this.segmentor = segmentor;
        this.quantifier = quantifier;
        this.props = props;
    }

    /**
     * @param imageRel 样品照片相对路径
     * @return 特征表
     */
    public FeatureResult run(String imageRel, double weight, double length) {
        Path upload = props.getUploadPath();

        // 1) 预处理 + 质量检查
        PreprocessResult pre = preprocessor.process(ImageStorage.resolve(upload, imageRel));
        if (!pre.isPassQuality()) {
            throw new PipelineException("质量检查", pre.getQualityMessage());
        }

        // 2) 分割
        SegmentationResult seg = segmentor.segment(pre, imageRel);

        // 3) 特征量化 + 参考等级
        return quantifier.quantify(seg, weight, length, imageRel);
    }
}
